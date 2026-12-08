use anyhow::Result;
use chrono::{DateTime, Utc};
use rusqlite::{params, OptionalExtension};

use crate::models::{ArchivedMedia, RepostRecord};

use super::Database;

impl Database {
    pub fn delete_reposts_by_target(&self, target_id: &str) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute("DELETE FROM target_reposts WHERE target_id = ?1", params![target_id])?;
        Ok(())
    }


    pub fn count_reposts_by_target(&self, target_id: &str) -> i64 {
        let conn = self.lock_conn();
        conn.query_row(
            "SELECT COUNT(*) FROM target_reposts WHERE target_id = ?1",
            params![target_id],
            |r| r.get(0),
        )
        .unwrap_or(0)
    }

    // --- Reposts Archiving & Smart Cache ---

    fn map_repost_row(r: &rusqlite::Row<'_>) -> rusqlite::Result<RepostRecord> {
        Ok(RepostRecord {
            id: r.get(0)?,
            target_id: r.get(1)?,
            target_username: r.get(2)?,
            original_shortcode: r.get(3)?,
            original_media_id: r.get(4)?,
            original_author_username: r.get(5)?,
            original_author_full_name: r.get(6)?,
            media_type: r.get(7)?,
            caption: r.get(8)?,
            thumbnail_url: r.get(9)?,
            is_own_post: r.get(10)?,
            reposted_at: r.get(11)?,
            first_seen_at: r.get(12)?,
            last_seen_at: r.get(13)?,
            is_vanished: r.get(14)?,
            vanished_at: r.get(15)?,
            cache_relative_path: r.get(16)?,
            cache_size_bytes: r.get(17)?,
            last_accessed_at: r.get(18)?,
        })
    }

    pub fn upsert_repost(&self, item: &RepostRecord) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "INSERT INTO target_reposts (
                id, target_id, target_username, original_shortcode, original_media_id,
                original_author_username, original_author_full_name, media_type, caption,
                thumbnail_url, is_own_post, reposted_at, first_seen_at, last_seen_at,
                is_vanished, vanished_at, cache_relative_path, cache_size_bytes, last_accessed_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19)
            ON CONFLICT(id) DO UPDATE SET
                original_media_id = COALESCE(NULLIF(excluded.original_media_id, ''), target_reposts.original_media_id),
                original_author_username = CASE WHEN excluded.original_author_username != '' THEN excluded.original_author_username ELSE target_reposts.original_author_username END,
                original_author_full_name = CASE WHEN excluded.original_author_full_name != '' THEN excluded.original_author_full_name ELSE target_reposts.original_author_full_name END,
                media_type = excluded.media_type,
                caption = CASE WHEN excluded.caption != '' THEN excluded.caption ELSE target_reposts.caption END,
                thumbnail_url = CASE WHEN excluded.thumbnail_url != '' THEN excluded.thumbnail_url ELSE target_reposts.thumbnail_url END,
                is_own_post = excluded.is_own_post,
                last_seen_at = excluded.last_seen_at,
                is_vanished = excluded.is_vanished,
                vanished_at = excluded.vanished_at",
            params![
                item.id,
                item.target_id,
                item.target_username,
                item.original_shortcode,
                item.original_media_id,
                item.original_author_username,
                item.original_author_full_name,
                item.media_type,
                item.caption,
                item.thumbnail_url,
                item.is_own_post,
                item.reposted_at,
                item.first_seen_at,
                item.last_seen_at,
                item.is_vanished,
                item.vanished_at,
                item.cache_relative_path,
                item.cache_size_bytes,
                item.last_accessed_at,
            ],
        )?;
        Ok(())
    }

    pub fn list_reposts_by_target(&self, target_id: &str) -> Result<Vec<RepostRecord>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, target_id, target_username, original_shortcode, original_media_id,
                    original_author_username, original_author_full_name, media_type, caption,
                    thumbnail_url, is_own_post, reposted_at, first_seen_at, last_seen_at,
                    is_vanished, vanished_at, cache_relative_path, cache_size_bytes, last_accessed_at
             FROM target_reposts
             WHERE target_id = ?1
             ORDER BY is_vanished ASC, reposted_at DESC, first_seen_at DESC",
        )?;
        let rows = stmt.query_map(params![target_id], Self::map_repost_row)?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn get_repost(&self, id: &str) -> Result<Option<RepostRecord>> {
        let conn = self.lock_conn();
        let row = conn
            .query_row(
                "SELECT id, target_id, target_username, original_shortcode, original_media_id,
                        original_author_username, original_author_full_name, media_type, caption,
                        thumbnail_url, is_own_post, reposted_at, first_seen_at, last_seen_at,
                        is_vanished, vanished_at, cache_relative_path, cache_size_bytes, last_accessed_at
                 FROM target_reposts WHERE id = ?1",
                params![id],
                Self::map_repost_row,
            )
            .optional()?;
        Ok(row)
    }

    pub fn mark_repost_vanished(&self, id: &str, vanished_at: i64) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE target_reposts SET is_vanished = 1, vanished_at = ?2 WHERE id = ?1",
            params![id, vanished_at],
        )?;
        Ok(())
    }

    pub fn update_repost_cache(
        &self,
        id: &str,
        cache_relative_path: Option<&str>,
        cache_size_bytes: i64,
        last_accessed_at: Option<i64>,
    ) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE target_reposts
             SET cache_relative_path = ?2, cache_size_bytes = ?3, last_accessed_at = ?4
             WHERE id = ?1",
            params![id, cache_relative_path, cache_size_bytes, last_accessed_at],
        )?;
        Ok(())
    }

    pub fn touch_repost_accessed(&self, id: &str, accessed_at: i64) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE target_reposts SET last_accessed_at = ?2 WHERE id = ?1",
            params![id, accessed_at],
        )?;
        Ok(())
    }

    pub fn find_completed_archive_by_shortcode(
        &self,
        shortcode: &str,
        prefer_target_id: &str,
    ) -> Result<Option<(ArchivedMedia, String)>> {
        let conn = self.lock_conn();
        let row = conn
            .query_row(
                "SELECT m.id, m.target_id, m.media_type, m.highlight_title, m.caption, m.cdn_url,
                        m.relative_file_path, m.file_size_bytes, m.posted_at, m.download_status,
                        m.downloaded_at, m.is_vanished, m.vanished_at, COALESCE(t.username, m.target_id)
                 FROM archived_media m
                 LEFT JOIN targets t ON t.id = m.target_id
                 WHERE (m.id = ?1 OR m.relative_file_path LIKE ('%' || ?1 || '%'))
                   AND m.download_status = 'completed'
                   AND m.relative_file_path != ''
                 ORDER BY CASE WHEN m.target_id = ?2 THEN 0 ELSE 1 END, m.file_size_bytes DESC
                 LIMIT 1",
                params![shortcode, prefer_target_id],
                |r| {
                    let posted_str: String = r.get(8)?;
                    let dl_str: Option<String> = r.get(10)?;
                    let van_str: Option<String> = r.get(12)?;
                    let media = ArchivedMedia {
                        id: r.get(0)?,
                        target_id: r.get(1)?,
                        media_type: r.get(2)?,
                        highlight_title: r.get(3)?,
                        caption: r.get(4)?,
                        cdn_url: r.get(5)?,
                        relative_file_path: r.get(6)?,
                        file_size_bytes: r.get(7)?,
                        posted_at: DateTime::parse_from_rfc3339(&posted_str)
                            .map(|d| d.with_timezone(&Utc))
                            .unwrap_or_else(|_| Utc::now()),
                        download_status: r.get(9)?,
                        downloaded_at: dl_str.and_then(|s| {
                            DateTime::parse_from_rfc3339(&s)
                                .map(|d| d.with_timezone(&Utc))
                                .ok()
                        }),
                        is_vanished: r.get(11)?,
                        vanished_at: van_str.and_then(|s| {
                            DateTime::parse_from_rfc3339(&s)
                                .map(|d| d.with_timezone(&Utc))
                                .ok()
                        }),
                    };
                    let owner_username: String = r.get(13)?;
                    Ok((media, owner_username))
                },
            )
            .optional()?;
        Ok(row)
    }

    pub fn list_cached_reposts_lru(&self) -> Result<Vec<RepostRecord>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, target_id, target_username, original_shortcode, original_media_id,
                    original_author_username, original_author_full_name, media_type, caption,
                    thumbnail_url, is_own_post, reposted_at, first_seen_at, last_seen_at,
                    is_vanished, vanished_at, cache_relative_path, cache_size_bytes, last_accessed_at
             FROM target_reposts
             WHERE cache_relative_path IS NOT NULL AND cache_relative_path != ''
             ORDER BY COALESCE(last_accessed_at, first_seen_at) ASC",
        )?;
        let rows = stmt.query_map([], Self::map_repost_row)?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn clear_all_repost_cache_metadata(&self) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE target_reposts SET cache_relative_path = NULL, cache_size_bytes = 0, last_accessed_at = NULL",
            [],
        )?;
        Ok(())
    }
}
