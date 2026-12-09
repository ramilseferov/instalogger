package com.instalogger.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        TargetEntity::class,
        ChangeLogEntity::class,
        AvatarHistoryEntity::class,
        NotificationEntity::class,
        HighlightEntity::class,
        HighlightMediaEntity::class,
        PostEntity::class,
        FollowerAuditEntity::class,
        FollowerHistoryEntity::class,
        MediaAssetEntity::class,
        ProviderHealthEntity::class,
        PostCommentEntity::class,
        RepostEntity::class,
        CommentTrackerEntity::class,
        CommentMediaAssetEntity::class
    ],
    version = 20,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun targetDao(): TargetDao
    abstract fun changeLogDao(): ChangeLogDao
    abstract fun avatarHistoryDao(): AvatarHistoryDao
    abstract fun notificationDao(): NotificationDao
    abstract fun highlightDao(): HighlightDao
    abstract fun postDao(): PostDao
    abstract fun followerAuditDao(): FollowerAuditDao
    abstract fun followerHistoryDao(): FollowerHistoryDao
    abstract fun mediaAssetDao(): MediaAssetDao
    abstract fun providerHealthDao(): ProviderHealthDao
    abstract fun postCommentDao(): PostCommentDao
    abstract fun repostDao(): RepostDao
    abstract fun commentTrackerDao(): CommentTrackerDao
    abstract fun commentMediaAssetDao(): CommentMediaAssetDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE targets ADD COLUMN avatarHash TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE targets ADD COLUMN profileHash TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE avatar_history ADD COLUMN fileHash TEXT DEFAULT NULL")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE posts ADD COLUMN mediaType TEXT NOT NULL DEFAULT 'image'")
                db.execSQL("ALTER TABLE posts ADD COLUMN slideCount INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE posts ADD COLUMN localThumbPath TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE posts ADD COLUMN durationSeconds INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE posts ADD COLUMN downloadEngine TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE posts ADD COLUMN downloadStatus TEXT NOT NULL DEFAULT 'pending'")

                db.execSQL(
                    """
                    UPDATE posts
                    SET mediaType = CASE WHEN isVideo != 0 THEN 'video' ELSE 'image' END,
                        downloadStatus = CASE WHEN localPath IS NOT NULL AND localPath != '' THEN 'complete' ELSE 'pending' END
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS media_assets (
                        id TEXT NOT NULL PRIMARY KEY,
                        postId TEXT NOT NULL,
                        username TEXT NOT NULL,
                        position INTEGER NOT NULL,
                        mediaType TEXT NOT NULL,
                        remoteUrl TEXT NOT NULL,
                        localVaultPath TEXT,
                        thumbVaultPath TEXT,
                        mimeType TEXT,
                        fileSize INTEGER NOT NULL,
                        sha256Hash TEXT,
                        width INTEGER NOT NULL,
                        height INTEGER NOT NULL,
                        durationSeconds INTEGER,
                        providerName TEXT,
                        archivedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_media_assets_postId ON media_assets (postId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_media_assets_username_sha256Hash ON media_assets (username, sha256Hash)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS provider_health (
                        providerId TEXT NOT NULL PRIMARY KEY,
                        status TEXT NOT NULL,
                        consecutiveFailures INTEGER NOT NULL,
                        cooldownUntil INTEGER NOT NULL,
                        successCount INTEGER NOT NULL,
                        failureCount INTEGER NOT NULL,
                        lastError TEXT,
                        updatedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE targets ADD COLUMN latestStoryAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE targets ADD COLUMN poolOverrideMode TEXT NOT NULL DEFAULT 'GLOBAL'")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolCustomThreshold INTEGER NOT NULL DEFAULT 50")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolCustomPercent REAL NOT NULL DEFAULT 0.5")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolCustomDigestMinutes INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolCustomCooldownMinutes INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolApplyToFollowing INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolFollowerBaseline INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolFollowerStartedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolFollowerLastAlertAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolFollowerGrossGain INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolFollowerGrossLoss INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolFollowingBaseline INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolFollowingStartedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolFollowingLastAlertAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE targets ADD COLUMN poolPendingFlickerCount INTEGER NOT NULL DEFAULT -1")
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS post_comments (
                        id TEXT NOT NULL PRIMARY KEY,
                        postId TEXT NOT NULL,
                        mediaId TEXT,
                        username TEXT NOT NULL,
                        parentCommentId TEXT,
                        authorUsername TEXT NOT NULL,
                        authorId TEXT,
                        authorFullName TEXT NOT NULL DEFAULT '',
                        authorAvatarUrl TEXT,
                        isAuthorVerified INTEGER NOT NULL DEFAULT 0,
                        text TEXT NOT NULL,
                        likeCount INTEGER NOT NULL DEFAULT 0,
                        replyCount INTEGER NOT NULL DEFAULT 0,
                        createdAt INTEGER NOT NULL,
                        archivedAt INTEGER NOT NULL,
                        collectionStatus TEXT NOT NULL DEFAULT 'complete',
                        hasGifOrMedia INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_post_comments_postId ON post_comments (postId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_post_comments_username ON post_comments (username)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_post_comments_postId_parentCommentId ON post_comments (postId, parentCommentId)")
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE posts ADD COLUMN isVanished INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE posts ADD COLUMN vanishedAt INTEGER DEFAULT NULL")
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE highlights ADD COLUMN isVanished INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE highlights ADD COLUMN vanishedAt INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE highlight_media ADD COLUMN fileSize INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE highlight_media ADD COLUMN isVanished INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE highlight_media ADD COLUMN vanishedAt INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE highlight_media ADD COLUMN archivedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS target_reposts (
                        id TEXT NOT NULL PRIMARY KEY,
                        targetUsername TEXT NOT NULL,
                        originalShortcode TEXT NOT NULL,
                        originalMediaId TEXT,
                        originalAuthorUsername TEXT NOT NULL DEFAULT '',
                        originalAuthorFullName TEXT NOT NULL DEFAULT '',
                        originalAuthorAvatarUrl TEXT,
                        mediaType TEXT NOT NULL DEFAULT 'image',
                        caption TEXT,
                        thumbnailUrl TEXT NOT NULL DEFAULT '',
                        videoUrl TEXT,
                        repostedAt INTEGER NOT NULL,
                        firstSeenAt INTEGER NOT NULL,
                        lastSeenAt INTEGER NOT NULL,
                        isVanished INTEGER NOT NULL DEFAULT 0,
                        vanishedAt INTEGER,
                        cacheLocalPath TEXT,
                        cacheThumbPath TEXT,
                        cacheSizeBytes INTEGER NOT NULL DEFAULT 0,
                        cachedAt INTEGER,
                        lastAccessedAt INTEGER
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_target_reposts_targetUsername ON target_reposts (targetUsername)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_target_reposts_originalShortcode ON target_reposts (originalShortcode)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_target_reposts_targetUsername_isVanished ON target_reposts (targetUsername, isVanished)")
            }
        }

        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notifications ADD COLUMN mediaThumbnailPath TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE notifications ADD COLUMN mediaType TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE notifications ADD COLUMN refId TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE notifications ADD COLUMN subtitleMeta TEXT DEFAULT NULL")

                db.execSQL("ALTER TABLE change_logs ADD COLUMN mediaThumbnailPath TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE change_logs ADD COLUMN mediaType TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE change_logs ADD COLUMN refId TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE change_logs ADD COLUMN subtitleMeta TEXT DEFAULT NULL")

                db.execSQL("ALTER TABLE highlight_media ADD COLUMN downloadStatus TEXT NOT NULL DEFAULT 'pending'")
                db.execSQL(
                    """
                    UPDATE highlight_media
                    SET downloadStatus = CASE
                        WHEN localPath IS NOT NULL AND localPath != '' AND localPath NOT LIKE 'http%' THEN 'complete'
                        ELSE 'pending'
                    END
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE target_reposts ADD COLUMN likeCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE target_reposts ADD COLUMN commentCount INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE post_comments ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN deletedAt INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN firstSeenAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN lastSeenAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN replyToUsername TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN threadDepth INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN rawMetadataJson TEXT DEFAULT NULL")

                db.execSQL(
                    """
                    UPDATE post_comments
                    SET firstSeenAt = CASE WHEN createdAt > 0 THEN createdAt ELSE archivedAt END,
                        lastSeenAt = archivedAt,
                        threadDepth = CASE WHEN parentCommentId IS NOT NULL AND parentCommentId != '' THEN 1 ELSE 0 END
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_post_comments_username_isDeleted ON post_comments (username, isDeleted)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_post_comments_authorUsername ON post_comments (authorUsername)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS comment_trackers (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        targetUsername TEXT NOT NULL,
                        ruleType TEXT NOT NULL,
                        watchedUsername TEXT,
                        postShortcode TEXT,
                        keyword TEXT,
                        notifyOnNew INTEGER NOT NULL DEFAULT 1,
                        notifyOnDelete INTEGER NOT NULL DEFAULT 1,
                        isEnabled INTEGER NOT NULL DEFAULT 1,
                        createdAt INTEGER NOT NULL,
                        lastTriggeredAt INTEGER,
                        triggerCount INTEGER NOT NULL DEFAULT 0,
                        note TEXT NOT NULL DEFAULT ''
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_comment_trackers_targetUsername ON comment_trackers (targetUsername)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_comment_trackers_targetUsername_isEnabled ON comment_trackers (targetUsername, isEnabled)")
            }
        }

        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE post_comments ADD COLUMN mediaAttachmentKey TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN mediaAttachmentType TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN mediaAttachmentUrl TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN mediaPreviewUrl TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN mediaWidth INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN mediaHeight INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE post_comments ADD COLUMN mediaTitle TEXT DEFAULT NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_post_comments_mediaAttachmentKey ON post_comments (mediaAttachmentKey)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS comment_media_assets (
                        dedupKey TEXT NOT NULL PRIMARY KEY,
                        mediaType TEXT NOT NULL DEFAULT 'gif',
                        remoteUrl TEXT NOT NULL,
                        previewUrl TEXT,
                        title TEXT,
                        width INTEGER NOT NULL DEFAULT 0,
                        height INTEGER NOT NULL DEFAULT 0,
                        referenceCount INTEGER NOT NULL DEFAULT 1,
                        firstSeenAt INTEGER NOT NULL,
                        lastSeenAt INTEGER NOT NULL,
                        localSavedPath TEXT
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE targets ADD COLUMN apiGatewayPolicy TEXT NOT NULL DEFAULT 'GLOBAL'")
                db.execSQL("ALTER TABLE targets ADD COLUMN syncStories INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE targets ADD COLUMN syncHighlights INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE targets ADD COLUMN syncPosts INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE targets ADD COLUMN syncReposts INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE targets ADD COLUMN syncAudience INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE targets ADD COLUMN storiesCheckIntervalMinutes INTEGER NOT NULL DEFAULT 15")
                db.execSQL("ALTER TABLE targets ADD COLUMN postsCheckIntervalMinutes INTEGER NOT NULL DEFAULT 30")

                // Repair any existing highlight/story/post timestamps accidentally stored in Unix seconds (1970-01-21 bug)
                db.execSQL(
                    """
                    UPDATE highlight_media
                    SET takenAt = takenAt * 1000
                    WHERE takenAt >= 946684800 AND takenAt < 100000000000
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE highlight_media
                    SET takenAt = archivedAt
                    WHERE (takenAt <= 0 OR takenAt < 946684800000) AND archivedAt >= 946684800000
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE posts
                    SET postedAt = postedAt * 1000
                    WHERE postedAt >= 946684800 AND postedAt < 100000000000
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE targets
                    SET latestStoryAt = latestStoryAt * 1000
                    WHERE latestStoryAt >= 946684800 AND latestStoryAt < 100000000000
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE targets ADD COLUMN sessionPolicy TEXT NOT NULL DEFAULT 'AUTO'")
            }
        }

        private val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE targets ADD COLUMN accountJoinedDate TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE targets ADD COLUMN accountCountry TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE targets ADD COLUMN isVerified INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE targets ADD COLUMN accountAboutCheckedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "instalogger_standalone.db"
                )
                    .addMigrations(MIGRATION_3_4, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20)
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
