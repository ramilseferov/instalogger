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
        let conn = self.lock_conn();
        let now = Utc::now().to_rfc3339();
        conn.execute(
            "INSERT INTO notifications (target_id, username, event_type, title, body, is_read, timestamp)
             VALUES (?1, ?2, ?3, ?4, ?5, 0, ?6)",
            params![target_id, username, event_type, title, body, now],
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
                "timestamp": now
            }
        }));
        Ok(id)
    }

    pub fn list_notifications(&self, limit: i64) -> Result<Vec<NotificationRecord>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, target_id, username, event_type, title, body, is_read, timestamp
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
            })
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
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
