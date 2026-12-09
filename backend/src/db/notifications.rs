use anyhow::Result;
use chrono::{DateTime, Utc};
use rusqlite::{params, OptionalExtension};

use crate::models::{NotificationRecord, NotificationRule};

use super::Database;

impl Database {
    pub fn insert_notification(
        &self,
        target_id: &str,
        username: &str,
        event_type: &str,
        title: &str,
        body: &str,
    ) -> Result<i64> {
        self.insert_notification_with_media(
            target_id,
            username,
            event_type,
            title,
            body,
            None,
            None,
            None,
        )
    }

    pub fn insert_notification_with_media(
        &self,
        target_id: &str,
        username: &str,
        event_type: &str,
        title: &str,
        body: &str,
        media_thumbnail: Option<&str>,
        media_type: Option<&str>,
        ref_id: Option<&str>,
    ) -> Result<i64> {
        let conn = self.lock_conn();
        let now = Utc::now().to_rfc3339();
        conn.execute(
            "INSERT INTO notifications (
                target_id, username, event_type, title, body, is_read, timestamp,
                media_thumbnail, media_type, ref_id
             ) VALUES (?1, ?2, ?3, ?4, ?5, 0, ?6, ?7, ?8, ?9)",
            params![
                target_id,
                username,
                event_type,
                title,
                body,
                now,
                media_thumbnail,
                media_type,
                ref_id,
            ],
        )?;
        let id = conn.last_insert_rowid();
        drop(conn);
        crate::api::dev_logs::broadcast_event(serde_json::json!({
            "type": "notification",
            "notification": {
                "id": id,
                "target_id": target_id,
                "username": username,
                "event_type": event_type,
                "title": title,
                "body": body,
                "is_read": false,
                "timestamp": now,
                "media_thumbnail": media_thumbnail,
                "media_type": media_type,
                "ref_id": ref_id
            }
        }));
        Ok(id)
    }

    pub fn list_notifications(&self, limit: i64) -> Result<Vec<NotificationRecord>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, target_id, username, event_type, title, body, is_read, timestamp,
                    media_thumbnail, media_type, ref_id
             FROM notifications ORDER BY id DESC LIMIT ?1",
        )?;
        let rows = stmt.query_map(params![limit.clamp(1, 500)], |row| {
            Ok(NotificationRecord {
                id: row.get(0)?,
                target_id: row.get(1)?,
                username: row.get(2)?,
                event_type: row.get(3)?,
                title: row.get(4)?,
                body: row.get(5)?,
                is_read: row.get(6)?,
                timestamp: DateTime::parse_from_rfc3339(&row.get::<_, String>(7)?)
                    .map(|dt| dt.with_timezone(&Utc))
                    .unwrap_or_else(|_| Utc::now()),
                media_thumbnail: row.get(8)?,
                media_type: row.get(9)?,
                ref_id: row.get(10)?,
            })
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        drop(stmt);

        // Enrich any media notification lacking thumbnail/ref_id from existing archive/repost/avatar rows
        for item in &mut out {
            let needs_thumb = item.media_thumbnail.as_deref().map(|s| s.trim().is_empty()).unwrap_or(true);
            if !needs_thumb {
                continue;
            }
            let ev = item.event_type.as_str();
            if ev == "avatar_change" {
                if let Ok(Some(pic)) = conn
                    .query_row(
                        "SELECT profile_pic_path FROM targets WHERE id = ?1 OR LOWER(username) = LOWER(?2) LIMIT 1",
                        params![item.target_id, item.username],
                        |r| r.get::<_, Option<String>>(0),
                    )
                    .optional()
                {
                    if let Some(p) = pic.filter(|s| !s.trim().is_empty()) {
                        item.media_thumbnail = Some(p);
                        item.media_type.get_or_insert_with(|| "avatar".to_string());
                    }
                }
            } else if ev.starts_with("post_") || ev.starts_with("story_") || ev.starts_with("highlight_") {
                let desired_types: (&str, &str) = if ev.starts_with("story_") {
                    ("story", "story")
                } else if ev.starts_with("highlight_") {
                    ("highlight", "highlight")
                } else {
                    ("post", "reel")
                };
                // Try matching shortcode from ref_id or /p/<code> in body first
                let ref_hint = item.ref_id.clone().or_else(|| extract_shortcode_from_text(&item.body));
                let found: Option<(String, String, String, String)> = if let Some(ref code) = ref_hint {
                    conn.query_row(
                        "SELECT id, media_type, relative_file_path, cdn_url
                         FROM archived_media
                         WHERE target_id = ?1 AND (id = ?2 OR id LIKE '%' || ?2)
                         ORDER BY posted_at DESC LIMIT 1",
                        params![item.target_id, code],
                        |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
                    )
                    .optional()
                    .ok()
                    .flatten()
                } else {
                    None
                }
                .or_else(|| {
                    conn.query_row(
                        "SELECT id, media_type, relative_file_path, cdn_url
                         FROM archived_media
                         WHERE target_id = ?1 AND (media_type = ?2 OR media_type = ?3)
                         ORDER BY posted_at DESC LIMIT 1",
                        params![item.target_id, desired_types.0, desired_types.1],
                        |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
                    )
                    .optional()
                    .ok()
                    .flatten()
                });
                if let Some((mid, mtype, rel_path, cdn_url)) = found {
                    if item.ref_id.is_none() {
                        item.ref_id = Some(mid);
                    }
                    let is_vid = rel_path.to_ascii_lowercase().ends_with(".mp4") || mtype == "reel";
                    item.media_type.get_or_insert_with(|| {
                        if is_vid && mtype == "post" { "video".to_string() } else { mtype }
                    });
                    if !rel_path.trim().is_empty() {
                        item.media_thumbnail = Some(rel_path);
                    } else if !cdn_url.trim().is_empty() {
                        item.media_thumbnail = Some(cdn_url);
                    }
                }
            } else if ev.starts_with("repost_") {
                if let Ok(Some((rid, shortcode, mtype, thumb, cache_path))) = conn
                    .query_row(
                        "SELECT id, original_shortcode, media_type, thumbnail_url, cache_relative_path
                         FROM target_reposts
                         WHERE target_id = ?1
                         ORDER BY reposted_at DESC LIMIT 1",
                        params![item.target_id],
                        |r| {
                            Ok((
                                r.get::<_, String>(0)?,
                                r.get::<_, String>(1)?,
                                r.get::<_, String>(2)?,
                                r.get::<_, String>(3)?,
                                r.get::<_, Option<String>>(4)?,
                            ))
                        },
                    )
                    .optional()
                {
                    if item.ref_id.is_none() {
                        item.ref_id = Some(if !shortcode.is_empty() { shortcode } else { rid });
                    }
                    item.media_type.get_or_insert(mtype);
                    if let Some(cp) = cache_path.filter(|s| !s.trim().is_empty()) {
                        item.media_thumbnail = Some(cp);
                    } else if !thumb.trim().is_empty() {
                        item.media_thumbnail = Some(thumb);
                    }
                }
            }
        }
        Ok(out)
    }

    pub fn mark_notifications_read(&self, id: Option<i64>) -> Result<()> {
        let conn = self.lock_conn();
        if let Some(nid) = id {
            conn.execute("UPDATE notifications SET is_read = 1 WHERE id = ?1", params![nid])?;
        } else {
            conn.execute("UPDATE notifications SET is_read = 1 WHERE is_read = 0", [])?;
        }
        Ok(())
    }

    pub fn delete_notification(&self, id: Option<i64>) -> Result<()> {
        let conn = self.lock_conn();
        if let Some(nid) = id {
            conn.execute("DELETE FROM notifications WHERE id = ?1", params![nid])?;
        } else {
            conn.execute("DELETE FROM notifications", [])?;
        }
        Ok(())
    }

    pub fn get_notification_rule(&self, scope_key: &str) -> Result<Option<NotificationRule>> {
        let conn = self.lock_conn();
        let row = conn
            .query_row(
                "SELECT scope_key, enabled, privacy_change, bio_change, avatar_change, post_count_change,
                        post_vanished, story_added, followers_change, following_change, quiet_start, quiet_end
                 FROM notification_rules WHERE scope_key = ?1",
                params![scope_key],
                |r| {
                    Ok(NotificationRule {
                        scope_key: r.get(0)?,
                        enabled: r.get(1)?,
                        privacy_change: r.get(2)?,
                        bio_change: r.get(3)?,
                        avatar_change: r.get(4)?,
                        post_count_change: r.get(5)?,
                        post_vanished: r.get(6)?,
                        story_added: r.get(7)?,
                        followers_change: r.get(8)?,
                        following_change: r.get(9)?,
                        quiet_start: r.get(10)?,
                        quiet_end: r.get(11)?,
                    })
                },
            )
            .optional()?;
        Ok(row)
    }

    pub fn list_notification_rules(&self) -> Result<Vec<NotificationRule>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT scope_key, enabled, privacy_change, bio_change, avatar_change, post_count_change,
                    post_vanished, story_added, followers_change, following_change, quiet_start, quiet_end
             FROM notification_rules ORDER BY scope_key ASC",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok(NotificationRule {
                scope_key: r.get(0)?,
                enabled: r.get(1)?,
                privacy_change: r.get(2)?,
                bio_change: r.get(3)?,
                avatar_change: r.get(4)?,
                post_count_change: r.get(5)?,
                post_vanished: r.get(6)?,
                story_added: r.get(7)?,
                followers_change: r.get(8)?,
                following_change: r.get(9)?,
                quiet_start: r.get(10)?,
                quiet_end: r.get(11)?,
            })
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn upsert_notification_rule(&self, rule: &NotificationRule) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "INSERT INTO notification_rules (
                scope_key, enabled, privacy_change, bio_change, avatar_change, post_count_change,
                post_vanished, story_added, followers_change, following_change, quiet_start, quiet_end
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)
             ON CONFLICT(scope_key) DO UPDATE SET
               enabled = excluded.enabled,
               privacy_change = excluded.privacy_change,
               bio_change = excluded.bio_change,
               avatar_change = excluded.avatar_change,
               post_count_change = excluded.post_count_change,
               post_vanished = excluded.post_vanished,
               story_added = excluded.story_added,
               followers_change = excluded.followers_change,
               following_change = excluded.following_change,
               quiet_start = excluded.quiet_start,
               quiet_end = excluded.quiet_end",
            params![
                rule.scope_key,
                rule.enabled,
                rule.privacy_change,
                rule.bio_change,
                rule.avatar_change,
                rule.post_count_change,
                rule.post_vanished,
                rule.story_added,
                rule.followers_change,
                rule.following_change,
                rule.quiet_start,
                rule.quiet_end,
            ],
        )?;
        Ok(())
    }

}

fn extract_shortcode_from_text(text: &str) -> Option<String> {
    for prefix in ["/p/", "/reel/", "/tv/"] {
        if let Some(pos) = text.find(prefix) {
            let rest = &text[pos + prefix.len()..];
            let code: String = rest
                .chars()
                .take_while(|c| c.is_ascii_alphanumeric() || *c == '_' || *c == '-')
                .collect();
            if code.len() >= 5 && code.len() <= 32 {
                return Some(code);
            }
        }
    }
    None
}
