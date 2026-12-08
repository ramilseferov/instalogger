use anyhow::Result;
use chrono::Utc;
use rusqlite::params;

use crate::models::{CommentTracker, PostComment};

use super::Database;

impl Database {
    pub fn upsert_post_comments(&self, comments: &[PostComment]) -> Result<()> {
        if comments.is_empty() {
            return Ok(());
        }
        let now_iso = Utc::now().to_rfc3339();
        let mut conn = self.lock_conn();
        let tx = conn.transaction()?;
        {
            let mut stmt = tx.prepare(
                "INSERT INTO post_comments (
                    id, post_id, target_id, parent_comment_id, author_username, author_full_name,
                    is_verified, text, like_count, reply_count, created_at, collection_status,
                    media_key, media_type, media_url, media_preview_url, media_width, media_height, media_title,
                    is_deleted, deleted_at, first_seen_at, last_seen_at
                 ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, 0, NULL, ?20, ?21)
                 ON CONFLICT(id) DO UPDATE SET
                   text = excluded.text,
                   like_count = excluded.like_count,
                   reply_count = excluded.reply_count,
                   collection_status = excluded.collection_status,
                   media_key = COALESCE(excluded.media_key, post_comments.media_key),
                   media_type = COALESCE(excluded.media_type, post_comments.media_type),
                   media_url = COALESCE(excluded.media_url, post_comments.media_url),
                   media_preview_url = COALESCE(excluded.media_preview_url, post_comments.media_preview_url),
                   media_width = CASE WHEN excluded.media_width > 0 THEN excluded.media_width ELSE post_comments.media_width END,
                   media_height = CASE WHEN excluded.media_height > 0 THEN excluded.media_height ELSE post_comments.media_height END,
                   media_title = COALESCE(excluded.media_title, post_comments.media_title),
                   is_deleted = 0,
                   deleted_at = NULL,
                   first_seen_at = COALESCE(post_comments.first_seen_at, excluded.first_seen_at),
                   last_seen_at = excluded.last_seen_at",
            )?;
            for c in comments {
                let first_seen = c.first_seen_at.as_deref().unwrap_or(&now_iso);
                let last_seen = c.last_seen_at.as_deref().unwrap_or(&now_iso);
                stmt.execute(params![
                    c.id,
                    c.post_id,
                    c.target_id,
                    c.parent_comment_id,
                    c.author_username,
                    c.author_full_name,
                    c.is_verified,
                    c.text,
                    c.like_count,
                    c.reply_count,
                    c.created_at,
                    c.collection_status,
                    c.media_key,
                    c.media_type,
                    c.media_url,
                    c.media_preview_url,
                    c.media_width,
                    c.media_height,
                    c.media_title,
                    first_seen,
                    last_seen,
                ])?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    pub fn mark_missing_comments_deleted(&self, post_id: &str, seen_ids: &[String]) -> Result<usize> {
        let now_iso = Utc::now().to_rfc3339();
        let seen_set: std::collections::HashSet<&str> = seen_ids.iter().map(|s| s.as_str()).collect();
        let mut conn = self.lock_conn();
        let existing: Vec<String> = {
            let mut stmt = conn.prepare(
                "SELECT id FROM post_comments WHERE post_id = ?1 AND COALESCE(is_deleted, 0) = 0",
            )?;
            let rows = stmt
                .query_map(params![post_id], |r| r.get::<_, String>(0))?
                .filter_map(|r| r.ok())
                .collect();
            rows
        };
        let to_mark: Vec<String> = existing
            .into_iter()
            .filter(|id| !seen_set.contains(id.as_str()))
            .collect();
        if to_mark.is_empty() {
            return Ok(0);
        }
        let tx = conn.transaction()?;
        {
            let mut upd = tx.prepare(
                "UPDATE post_comments SET is_deleted = 1, deleted_at = ?1 WHERE id = ?2",
            )?;
            for id in &to_mark {
                upd.execute(params![now_iso, id])?;
            }
        }
        tx.commit()?;
        Ok(to_mark.len())
    }

    pub fn list_post_comments(&self, post_id: &str) -> Result<Vec<PostComment>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, post_id, target_id, parent_comment_id, author_username, author_full_name,
                    is_verified, text, like_count, reply_count, created_at, collection_status,
                    media_key, media_type, media_url, media_preview_url,
                    COALESCE(media_width, 0), COALESCE(media_height, 0), media_title,
                    COALESCE(is_deleted, 0), deleted_at, first_seen_at, last_seen_at
             FROM post_comments WHERE post_id = ?1 ORDER BY is_deleted ASC, like_count DESC, created_at DESC",
        )?;
        let rows = stmt.query_map(params![post_id], |row| {
            Ok(PostComment {
                id: row.get(0)?,
                post_id: row.get(1)?,
                target_id: row.get(2)?,
                parent_comment_id: row.get(3)?,
                author_username: row.get(4)?,
                author_full_name: row.get(5)?,
                is_verified: row.get(6)?,
                text: row.get(7)?,
                like_count: row.get(8)?,
                reply_count: row.get(9)?,
                created_at: row.get(10)?,
                collection_status: row.get(11)?,
                media_key: row.get(12)?,
                media_type: row.get(13)?,
                media_url: row.get(14)?,
                media_preview_url: row.get(15)?,
                media_width: row.get(16)?,
                media_height: row.get(17)?,
                media_title: row.get(18)?,
                is_deleted: row.get(19)?,
                deleted_at: row.get(20)?,
                first_seen_at: row.get(21)?,
                last_seen_at: row.get(22)?,
            })
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn list_target_comments(&self, target_id: &str) -> Result<Vec<PostComment>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, post_id, target_id, parent_comment_id, author_username, author_full_name,
                    is_verified, text, like_count, reply_count, created_at, collection_status,
                    media_key, media_type, media_url, media_preview_url,
                    COALESCE(media_width, 0), COALESCE(media_height, 0), media_title,
                    COALESCE(is_deleted, 0), deleted_at, first_seen_at, last_seen_at
             FROM post_comments WHERE target_id = ?1 ORDER BY is_deleted ASC, created_at DESC",
        )?;
        let rows = stmt.query_map(params![target_id], |row| {
            Ok(PostComment {
                id: row.get(0)?,
                post_id: row.get(1)?,
                target_id: row.get(2)?,
                parent_comment_id: row.get(3)?,
                author_username: row.get(4)?,
                author_full_name: row.get(5)?,
                is_verified: row.get(6)?,
                text: row.get(7)?,
                like_count: row.get(8)?,
                reply_count: row.get(9)?,
                created_at: row.get(10)?,
                collection_status: row.get(11)?,
                media_key: row.get(12)?,
                media_type: row.get(13)?,
                media_url: row.get(14)?,
                media_preview_url: row.get(15)?,
                media_width: row.get(16)?,
                media_height: row.get(17)?,
                media_title: row.get(18)?,
                is_deleted: row.get(19)?,
                deleted_at: row.get(20)?,
                first_seen_at: row.get(21)?,
                last_seen_at: row.get(22)?,
            })
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn list_comment_trackers(&self) -> Result<Vec<CommentTracker>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, target_id, tracked_username, note, enabled, created_at
             FROM comment_trackers ORDER BY id DESC",
        )?;
        let rows = stmt.query_map([], |row| {
            Ok(CommentTracker {
                id: row.get(0)?,
                target_id: row.get(1)?,
                tracked_username: row.get(2)?,
                note: row.get(3)?,
                enabled: row.get(4)?,
                created_at: row.get(5)?,
            })
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn add_comment_tracker(
        &self,
        target_id: Option<&str>,
        tracked_username: &str,
        note: &str,
    ) -> Result<CommentTracker> {
        let clean_user = tracked_username.trim().trim_start_matches('@').to_lowercase();
        let now = Utc::now().to_rfc3339();
        let conn = self.lock_conn();
        conn.execute(
            "INSERT INTO comment_trackers (target_id, tracked_username, note, enabled, created_at)
             VALUES (?1, ?2, ?3, 1, ?4)",
            params![target_id, clean_user, note.trim(), now],
        )?;
        let id = conn.last_insert_rowid();
        Ok(CommentTracker {
            id,
            target_id: target_id.map(|s| s.to_string()),
            tracked_username: clean_user,
            note: note.trim().to_string(),
            enabled: true,
            created_at: now,
        })
    }

    pub fn delete_comment_tracker(&self, id: i64) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute("DELETE FROM comment_trackers WHERE id = ?1", params![id])?;
        Ok(())
    }

    pub fn set_comment_tracker_enabled(&self, id: i64, enabled: bool) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE comment_trackers SET enabled = ?1 WHERE id = ?2",
            params![enabled, id],
        )?;
        Ok(())
    }

    pub fn clear_all_comment_media_cache(&self) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE comment_media_assets SET cache_relative_path = NULL, cache_size_bytes = 0",
            [],
        )?;
        Ok(())
    }

    /// Silently records deduplicated GIF/sticker metadata from comments without downloading binaries.
    pub fn upsert_comment_media_assets(&self, comments: &[PostComment]) -> Result<()> {
        let with_media: Vec<&PostComment> = comments
            .iter()
            .filter(|c| {
                c.media_key.as_deref().map(|s| !s.is_empty()).unwrap_or(false)
                    && c.media_url.as_deref().map(|s| !s.is_empty()).unwrap_or(false)
            })
            .collect();
        if with_media.is_empty() {
            return Ok(());
        }
        let mut conn = self.lock_conn();
        let tx = conn.transaction()?;
        {
            let mut stmt = tx.prepare(
                "INSERT INTO comment_media_assets (
                    dedup_key, media_type, remote_url, preview_url, title, width, height
                 ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
                 ON CONFLICT(dedup_key) DO UPDATE SET
                   media_type = COALESCE(NULLIF(excluded.media_type, ''), comment_media_assets.media_type),
                   remote_url = COALESCE(NULLIF(excluded.remote_url, ''), comment_media_assets.remote_url),
                   preview_url = COALESCE(NULLIF(excluded.preview_url, ''), comment_media_assets.preview_url),
                   title = COALESCE(NULLIF(excluded.title, ''), comment_media_assets.title),
                   width = CASE WHEN excluded.width > 0 THEN excluded.width ELSE comment_media_assets.width END,
                   height = CASE WHEN excluded.height > 0 THEN excluded.height ELSE comment_media_assets.height END",
            )?;
            for c in with_media {
                if let (Some(key), Some(url)) = (c.media_key.as_deref(), c.media_url.as_deref()) {
                    stmt.execute(params![
                        key,
                        c.media_type.as_deref().unwrap_or("gif"),
                        url,
                        c.media_preview_url,
                        c.media_title,
                        c.media_width,
                        c.media_height,
                    ])?;
                }
            }
        }
        tx.commit()?;
        Ok(())
    }

    pub fn get_comment_media_asset(
        &self,
        dedup_key: &str,
    ) -> Result<Option<crate::models::CommentMediaAsset>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT dedup_key, media_type, remote_url, preview_url, title,
                    COALESCE(width, 0), COALESCE(height, 0),
                    cache_relative_path, COALESCE(cache_size_bytes, 0), last_accessed_at
             FROM comment_media_assets WHERE dedup_key = ?1 LIMIT 1",
        )?;
        let mut rows = stmt.query_map(params![dedup_key], |row| {
            Ok(crate::models::CommentMediaAsset {
                dedup_key: row.get(0)?,
                media_type: row.get(1)?,
                remote_url: row.get(2)?,
                preview_url: row.get(3)?,
                title: row.get(4)?,
                width: row.get(5)?,
                height: row.get(6)?,
                cache_relative_path: row.get(7)?,
                cache_size_bytes: row.get(8)?,
                last_accessed_at: row.get(9)?,
            })
        })?;
        match rows.next() {
            Some(Ok(item)) => Ok(Some(item)),
            Some(Err(e)) => Err(e.into()),
            None => Ok(None),
        }
    }

    /// Updates cached file pointer & enforces a 64 MB shared deduplicated LRU cache budget.
    pub fn touch_comment_media_cache(
        &self,
        dedup_key: &str,
        rel_path: &str,
        size_bytes: i64,
    ) -> Result<Vec<String>> {
        let now_ts = Utc::now().timestamp();
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE comment_media_assets
             SET cache_relative_path = ?1, cache_size_bytes = ?2, last_accessed_at = ?3
             WHERE dedup_key = ?4",
            params![rel_path, size_bytes, now_ts, dedup_key],
        )?;

        const MAX_CACHE_BYTES: i64 = 64 * 1024 * 1024;
        let total: i64 = conn
            .query_row(
                "SELECT COALESCE(SUM(cache_size_bytes), 0) FROM comment_media_assets WHERE cache_relative_path IS NOT NULL",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);

        let mut evicted_paths = Vec::new();
        if total > MAX_CACHE_BYTES {
            let mut remaining = total;
            let mut stmt = conn.prepare(
                "SELECT dedup_key, cache_relative_path, cache_size_bytes
                 FROM comment_media_assets
                 WHERE cache_relative_path IS NOT NULL AND dedup_key != ?1
                 ORDER BY COALESCE(last_accessed_at, 0) ASC",
            )?;
            let candidates: Vec<(String, String, i64)> = stmt
                .query_map(params![dedup_key], |row| {
                    Ok((row.get(0)?, row.get(1)?, row.get(2)?))
                })?
                .filter_map(|r| r.ok())
                .collect();
            drop(stmt);

            for (evict_key, path, sz) in candidates {
                if remaining <= MAX_CACHE_BYTES {
                    break;
                }
                let _ = conn.execute(
                    "UPDATE comment_media_assets SET cache_relative_path = NULL, cache_size_bytes = 0 WHERE dedup_key = ?1",
                    params![evict_key],
                );
                remaining -= sz;
                evicted_paths.push(path);
            }
        }
        Ok(evicted_paths)
    }

    // --- Provider Health ---


    pub fn delete_comments_by_target(&self, target_id: &str) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute("DELETE FROM post_comments WHERE target_id = ?1", params![target_id])?;
        Ok(())
    }


    pub fn count_comments_by_target(&self, target_id: &str) -> i64 {
        let conn = self.lock_conn();
        conn.query_row(
            "SELECT COUNT(*) FROM post_comments WHERE target_id = ?1",
            params![target_id],
            |r| r.get(0),
        )
        .unwrap_or(0)
    }

}
