use anyhow::Result;
use chrono::{DateTime, Utc};
use rusqlite::{params, OptionalExtension};

use crate::models::{ArchivedMedia, MediaAsset, ProviderHealth};

use super::Database;

impl Database {
    pub fn upsert_media(&self, media: &ArchivedMedia) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "INSERT INTO archived_media (
                id, target_id, media_type, highlight_title, caption, cdn_url,
                relative_file_path, file_size_bytes, posted_at, download_status,
                downloaded_at, is_vanished, vanished_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)
            ON CONFLICT(id) DO UPDATE SET
                caption = excluded.caption,
                cdn_url = excluded.cdn_url,
                relative_file_path = CASE WHEN archived_media.download_status = 'completed' AND archived_media.file_size_bytes > 0 THEN archived_media.relative_file_path ELSE excluded.relative_file_path END,
                file_size_bytes = CASE WHEN excluded.file_size_bytes > 0 THEN excluded.file_size_bytes ELSE archived_media.file_size_bytes END,
                download_status = CASE WHEN archived_media.download_status = 'completed' AND archived_media.file_size_bytes > 0 THEN 'completed' ELSE excluded.download_status END,
                downloaded_at = COALESCE(excluded.downloaded_at, archived_media.downloaded_at),
                is_vanished = CASE WHEN excluded.is_vanished = 0 THEN 0 ELSE archived_media.is_vanished END,
                vanished_at = CASE WHEN excluded.is_vanished = 0 THEN NULL ELSE archived_media.vanished_at END",
            params![
                media.id,
                media.target_id,
                media.media_type,
                media.highlight_title,
                media.caption,
                media.cdn_url,
                media.relative_file_path,
                media.file_size_bytes,
                media.posted_at.to_rfc3339(),
                media.download_status,
                media.downloaded_at.map(|t| t.to_rfc3339()),
                media.is_vanished,
                media.vanished_at.map(|t| t.to_rfc3339()),
            ],
        )?;
        Ok(())
    }

    pub fn get_media(&self, id: &str) -> Result<Option<ArchivedMedia>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, target_id, media_type, highlight_title, caption, cdn_url,
                    relative_file_path, file_size_bytes, posted_at, download_status,
                    downloaded_at, is_vanished, vanished_at
             FROM archived_media WHERE id = ?1 LIMIT 1",
        )?;

        let media = stmt
            .query_row(params![id], |row| {
                Ok(ArchivedMedia {
                    id: row.get(0)?,
                    target_id: row.get(1)?,
                    media_type: row.get(2)?,
                    highlight_title: row.get(3)?,
                    caption: row.get(4)?,
                    cdn_url: row.get(5)?,
                    relative_file_path: row.get(6)?,
                    file_size_bytes: row.get(7)?,
                    posted_at: DateTime::parse_from_rfc3339(&row.get::<_, String>(8)?)
                        .map(|dt| dt.with_timezone(&Utc))
                        .unwrap_or_else(|_| Utc::now()),
                    download_status: row.get(9)?,
                    downloaded_at: row
                        .get::<_, Option<String>>(10)?
                        .and_then(|s| DateTime::parse_from_rfc3339(&s).ok())
                        .map(|dt| dt.with_timezone(&Utc)),
                    is_vanished: row.get(11)?,
                    vanished_at: row
                        .get::<_, Option<String>>(12)?
                        .and_then(|s| DateTime::parse_from_rfc3339(&s).ok())
                        .map(|dt| dt.with_timezone(&Utc)),
                })
            })
            .optional()?;

        Ok(media)
    }

    pub fn mark_media_vanished(&self, id: &str) -> Result<()> {
        let conn = self.lock_conn();
        let now = Utc::now().to_rfc3339();
        conn.execute(
            "UPDATE archived_media SET is_vanished = 1, vanished_at = ?1 WHERE id = ?2",
            params![now, id],
        )?;
        Ok(())
    }

    pub fn mark_media_completed(&self, id: &str, file_size_bytes: i64) -> Result<()> {
        let conn = self.lock_conn();
        let now = Utc::now().to_rfc3339();
        conn.execute(
            "UPDATE archived_media SET download_status = 'completed', downloaded_at = ?1, file_size_bytes = ?2 WHERE id = ?3",
            params![now, file_size_bytes, id],
        )?;
        Ok(())
    }

    pub fn update_media_hydrated(&self, id: &str, relative_file_path: &str, file_size_bytes: i64) -> Result<()> {
        let conn = self.lock_conn();
        let now = Utc::now().to_rfc3339();
        conn.execute(
            "UPDATE archived_media SET relative_file_path = ?1, file_size_bytes = ?2, download_status = 'completed', downloaded_at = ?3 WHERE id = ?4",
            params![relative_file_path, file_size_bytes, now, id],
        )?;
        Ok(())
    }

    pub fn list_media_by_target(
        &self,
        target_id: &str,
        media_type: Option<&str>,
    ) -> Result<Vec<ArchivedMedia>> {
        let conn = self.lock_conn();
        let base_select = "SELECT id, target_id, media_type, highlight_title, caption, cdn_url,
                                  relative_file_path, file_size_bytes, posted_at, download_status,
                                  downloaded_at, is_vanished, vanished_at
                           FROM archived_media
                           WHERE (target_id = ?1
                              OR target_id = (SELECT id FROM targets WHERE LOWER(username) = LOWER(?1) LIMIT 1)
                              OR LOWER(target_id) = LOWER((SELECT username FROM targets WHERE id = ?1 LIMIT 1)))";

        let map_row = |row: &rusqlite::Row| {
            Ok(ArchivedMedia {
                id: row.get(0)?,
                target_id: row.get(1)?,
                media_type: row.get(2)?,
                highlight_title: row.get(3)?,
                caption: row.get(4)?,
                cdn_url: row.get(5)?,
                relative_file_path: row.get(6)?,
                file_size_bytes: row.get(7)?,
                posted_at: DateTime::parse_from_rfc3339(&row.get::<_, String>(8)?)
                    .map(|dt| dt.with_timezone(&Utc))
                    .unwrap_or_else(|_| Utc::now()),
                download_status: row.get(9)?,
                downloaded_at: row
                    .get::<_, Option<String>>(10)?
                    .and_then(|s| DateTime::parse_from_rfc3339(&s).ok())
                    .map(|dt| dt.with_timezone(&Utc)),
                is_vanished: row.get(11)?,
                vanished_at: row
                    .get::<_, Option<String>>(12)?
                    .and_then(|s| DateTime::parse_from_rfc3339(&s).ok())
                    .map(|dt| dt.with_timezone(&Utc)),
            })
        };

        let mut items = Vec::new();
        match media_type {
            Some("vanished") => {
                let sql = format!("{} AND is_vanished = 1 ORDER BY posted_at DESC", base_select);
                let mut stmt = conn.prepare(&sql)?;
                let rows = stmt.query_map(params![target_id], map_row)?;
                for r in rows {
                    items.push(r?);
                }
            }
            Some(mt) => {
                let sql = format!("{} AND media_type = ?2 ORDER BY posted_at DESC", base_select);
                let mut stmt = conn.prepare(&sql)?;
                let rows = stmt.query_map(params![target_id, mt], map_row)?;
                for r in rows {
                    items.push(r?);
                }
            }
            None => {
                let sql = format!("{} ORDER BY posted_at DESC", base_select);
                let mut stmt = conn.prepare(&sql)?;
                let rows = stmt.query_map(params![target_id], map_row)?;
                for r in rows {
                    items.push(r?);
                }
            }
        }

        Ok(items)
    }

    // --- Settings ---


    pub fn upsert_media_assets(&self, assets: &[MediaAsset]) -> Result<()> {
        if assets.is_empty() {
            return Ok(());
        }
        let mut conn = self.lock_conn();
        let tx = conn.transaction()?;
        {
            let mut stmt = tx.prepare(
                "INSERT INTO media_assets (id, media_id, target_id, position, media_type, cdn_url, relative_file_path, file_size_bytes)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
                 ON CONFLICT(id) DO UPDATE SET
                   cdn_url = excluded.cdn_url,
                   relative_file_path = CASE WHEN excluded.relative_file_path != '' THEN excluded.relative_file_path ELSE media_assets.relative_file_path END,
                   file_size_bytes = CASE WHEN excluded.file_size_bytes > 0 THEN excluded.file_size_bytes ELSE media_assets.file_size_bytes END",
            )?;
            for a in assets {
                stmt.execute(params![
                    a.id,
                    a.media_id,
                    a.target_id,
                    a.position,
                    a.media_type,
                    a.cdn_url,
                    a.relative_file_path,
                    a.file_size_bytes,
                ])?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    pub fn list_media_assets(&self, media_id: &str) -> Result<Vec<MediaAsset>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, media_id, target_id, position, media_type, cdn_url, relative_file_path, file_size_bytes
             FROM media_assets WHERE media_id = ?1 ORDER BY position ASC",
        )?;
        let rows = stmt.query_map(params![media_id], |row| {
            Ok(MediaAsset {
                id: row.get(0)?,
                media_id: row.get(1)?,
                target_id: row.get(2)?,
                position: row.get(3)?,
                media_type: row.get(4)?,
                cdn_url: row.get(5)?,
                relative_file_path: row.get(6)?,
                file_size_bytes: row.get(7)?,
            })
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    // --- Post Comments ---


    pub fn record_provider_result(
        &self,
        provider_id: &str,
        success: bool,
        last_error: Option<&str>,
    ) -> Result<()> {
        let conn = self.lock_conn();
        let now = Utc::now();
        let now_iso = now.to_rfc3339();
        let existing: Option<(i64, i64, i64)> = conn
            .query_row(
                "SELECT consecutive_failures, success_count, failure_count FROM provider_health WHERE provider_id = ?1",
                params![provider_id],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
            )
            .optional()?;
        let (prev_cf, prev_ok, prev_fail) = existing.unwrap_or((0, 0, 0));
        let (cf, ok_c, fail_c, status, cooldown_until, err_val) = if success {
            (0, prev_ok + 1, prev_fail, "healthy", 0i64, None)
        } else {
            let ncf = prev_cf + 1;
            let cd = if ncf >= 3 {
                now.timestamp() + 300
            } else {
                0
            };
            let st = if ncf >= 3 { "cooldown" } else { "degraded" };
            (ncf, prev_ok, prev_fail + 1, st, cd, last_error)
        };
        conn.execute(
            "INSERT INTO provider_health (provider_id, status, consecutive_failures, cooldown_until, success_count, failure_count, last_error, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
             ON CONFLICT(provider_id) DO UPDATE SET
               status = excluded.status,
               consecutive_failures = excluded.consecutive_failures,
               cooldown_until = excluded.cooldown_until,
               success_count = excluded.success_count,
               failure_count = excluded.failure_count,
               last_error = excluded.last_error,
               updated_at = excluded.updated_at",
            params![provider_id, status, cf, cooldown_until, ok_c, fail_c, err_val, now_iso],
        )?;
        Ok(())
    }

    pub fn list_provider_health(&self) -> Result<Vec<ProviderHealth>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT provider_id, status, consecutive_failures, cooldown_until, success_count, failure_count, last_error, updated_at
             FROM provider_health ORDER BY provider_id ASC",
        )?;
        let rows = stmt.query_map([], |row| {
            Ok(ProviderHealth {
                provider_id: row.get(0)?,
                status: row.get(1)?,
                consecutive_failures: row.get(2)?,
                cooldown_until: row.get(3)?,
                success_count: row.get(4)?,
                failure_count: row.get(5)?,
                last_error: row.get(6)?,
                updated_at: DateTime::parse_from_rfc3339(&row.get::<_, String>(7)?)
                    .map(|dt| dt.with_timezone(&Utc))
                    .unwrap_or_else(|_| Utc::now()),
            })
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn reset_provider_health(&self) -> Result<()> {
        let conn = self.lock_conn();
        let now = Utc::now().to_rfc3339();
        conn.execute(
            "UPDATE provider_health SET status = 'healthy', consecutive_failures = 0, cooldown_until = 0, last_error = NULL, updated_at = ?1",
            params![now],
        )?;
        Ok(())
    }

    // --- Notifications Inbox & Rules ---


    pub fn delete_media_item(&self, id: &str) -> Result<Option<ArchivedMedia>> {
        let existing = self.get_media(id)?;
        let conn = self.lock_conn();
        conn.execute("DELETE FROM media_assets WHERE media_id = ?1", params![id])?;
        conn.execute("DELETE FROM archived_media WHERE id = ?1", params![id])?;
        Ok(existing)
    }

    pub fn delete_media_by_target(&self, target_id: &str) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute("DELETE FROM media_assets WHERE target_id = ?1", params![target_id])?;
        conn.execute("DELETE FROM archived_media WHERE target_id = ?1", params![target_id])?;
        Ok(())
    }

    pub fn delete_media_by_target_and_type(&self, target_id: &str, media_type: &str) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "DELETE FROM media_assets WHERE target_id = ?1 AND media_id IN (SELECT id FROM archived_media WHERE target_id = ?1 AND media_type = ?2)",
            params![target_id, media_type],
        )?;
        conn.execute(
            "DELETE FROM archived_media WHERE target_id = ?1 AND media_type = ?2",
            params![target_id, media_type],
        )?;
        Ok(())
    }

}
