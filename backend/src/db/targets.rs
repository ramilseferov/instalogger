use anyhow::Result;
use chrono::{DateTime, Utc};
use rusqlite::{params, OptionalExtension};

use crate::models::{
    ChangeLog, FollowerAudit, FollowerHistoryPoint, RelationshipUser, Target,
};

use super::Database;

impl Database {
    pub fn create_target(&self, target: &Target) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "INSERT INTO targets (
                id, username, full_name, biography, is_private, followed_by_viewer,
                media_count, followers_count, following_count, latest_story_at,
                profile_pic_path, avatar_hash, profile_hash, status, turbo_mode,
                check_interval_seconds, session_policy, api_gateway_policy,
                last_checked_at, last_status_change_at, created_at,
                account_joined_date, account_country, is_verified, account_about_checked_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22, ?23, ?24, ?25)",
            params![
                target.id,
                target.username,
                target.full_name,
                target.biography,
                target.is_private,
                target.followed_by_viewer,
                target.media_count,
                target.followers_count,
                target.following_count,
                target.latest_story_at,
                target.profile_pic_path,
                target.avatar_hash,
                target.profile_hash,
                target.status,
                target.turbo_mode,
                target.check_interval_seconds,
                target.session_policy,
                target.api_gateway_policy,
                target.last_checked_at.map(|t| t.to_rfc3339()),
                target.last_status_change_at.map(|t| t.to_rfc3339()),
                target.created_at.to_rfc3339(),
                target.account_joined_date,
                target.account_country,
                target.is_verified,
                target.account_about_checked_at,
            ],
        )?;
        Ok(())
    }

    pub fn get_target(&self, id_or_username: &str) -> Result<Option<Target>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, username, full_name, biography, is_private, followed_by_viewer,
                    media_count, followers_count, following_count, latest_story_at,
                    profile_pic_path, avatar_hash, profile_hash, status, turbo_mode,
                    check_interval_seconds, session_policy, api_gateway_policy,
                    last_checked_at, last_status_change_at, created_at,
                    account_joined_date, account_country, is_verified, account_about_checked_at
             FROM targets WHERE id = ?1 OR LOWER(username) = LOWER(?1) LIMIT 1",
        )?;

        let target = stmt
            .query_row(params![id_or_username], |row| {
                Ok(Target {
                    id: row.get(0)?,
                    username: row.get(1)?,
                    full_name: row.get(2)?,
                    biography: row.get(3)?,
                    is_private: row.get(4)?,
                    followed_by_viewer: row.get(5)?,
                    media_count: row.get(6)?,
                    followers_count: row.get(7)?,
                    following_count: row.get(8)?,
                    latest_story_at: row.get(9)?,
                    profile_pic_path: row.get(10)?,
                    avatar_hash: row.get(11)?,
                    profile_hash: row.get(12)?,
                    status: row.get(13)?,
                    turbo_mode: row.get(14)?,
                    check_interval_seconds: row.get(15)?,
                    session_policy: row.get::<_, Option<String>>(16)?.unwrap_or_else(|| "auto".to_string()),
                    api_gateway_policy: row.get::<_, Option<String>>(17)?.unwrap_or_else(|| "global".to_string()),
                    last_checked_at: row
                        .get::<_, Option<String>>(18)?
                        .and_then(|s| DateTime::parse_from_rfc3339(&s).ok())
                        .map(|dt| dt.with_timezone(&Utc)),
                    last_status_change_at: row
                        .get::<_, Option<String>>(19)?
                        .and_then(|s| DateTime::parse_from_rfc3339(&s).ok())
                        .map(|dt| dt.with_timezone(&Utc)),
                    created_at: DateTime::parse_from_rfc3339(&row.get::<_, String>(20)?)
                        .map(|dt| dt.with_timezone(&Utc))
                        .unwrap_or_else(|_| Utc::now()),
                    account_joined_date: row.get(21)?,
                    account_country: row.get(22)?,
                    is_verified: row.get::<_, Option<bool>>(23)?.unwrap_or(false),
                    account_about_checked_at: row.get::<_, Option<i64>>(24)?.unwrap_or(0),
                })
            })
            .optional()?;

        Ok(target)
    }

    pub fn list_targets(&self) -> Result<Vec<Target>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, username, full_name, biography, is_private, followed_by_viewer,
                    media_count, followers_count, following_count, latest_story_at,
                    profile_pic_path, avatar_hash, profile_hash, status, turbo_mode,
                    check_interval_seconds, session_policy, api_gateway_policy,
                    last_checked_at, last_status_change_at, created_at,
                    account_joined_date, account_country, is_verified, account_about_checked_at
             FROM targets ORDER BY created_at DESC",
        )?;

        let rows = stmt.query_map([], |row| {
            Ok(Target {
                id: row.get(0)?,
                username: row.get(1)?,
                full_name: row.get(2)?,
                biography: row.get(3)?,
                is_private: row.get(4)?,
                followed_by_viewer: row.get(5)?,
                media_count: row.get(6)?,
                followers_count: row.get(7)?,
                following_count: row.get(8)?,
                latest_story_at: row.get(9)?,
                profile_pic_path: row.get(10)?,
                avatar_hash: row.get(11)?,
                profile_hash: row.get(12)?,
                status: row.get(13)?,
                turbo_mode: row.get(14)?,
                check_interval_seconds: row.get(15)?,
                session_policy: row.get::<_, Option<String>>(16)?.unwrap_or_else(|| "auto".to_string()),
                api_gateway_policy: row.get::<_, Option<String>>(17)?.unwrap_or_else(|| "global".to_string()),
                last_checked_at: row
                    .get::<_, Option<String>>(18)?
                    .and_then(|s| DateTime::parse_from_rfc3339(&s).ok())
                    .map(|dt| dt.with_timezone(&Utc)),
                last_status_change_at: row
                    .get::<_, Option<String>>(19)?
                    .and_then(|s| DateTime::parse_from_rfc3339(&s).ok())
                    .map(|dt| dt.with_timezone(&Utc)),
                created_at: DateTime::parse_from_rfc3339(&row.get::<_, String>(20)?)
                    .map(|dt| dt.with_timezone(&Utc))
                    .unwrap_or_else(|_| Utc::now()),
                account_joined_date: row.get(21)?,
                account_country: row.get(22)?,
                is_verified: row.get::<_, Option<bool>>(23)?.unwrap_or(false),
                account_about_checked_at: row.get::<_, Option<i64>>(24)?.unwrap_or(0),
            })
        })?;

        let mut targets = Vec::new();
        for r in rows {
            targets.push(r?);
        }
        Ok(targets)
    }

    pub fn update_target_account_about(
        &self,
        id: &str,
        joined_date: Option<&str>,
        country: Option<&str>,
        is_verified: bool,
        checked_at: i64,
    ) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE targets SET
                account_joined_date = COALESCE(?1, account_joined_date),
                account_country = COALESCE(?2, account_country),
                is_verified = ?3,
                account_about_checked_at = ?4
             WHERE id = ?5 OR LOWER(username) = LOWER(?5)",
            params![joined_date, country, is_verified, checked_at, id],
        )?;
        Ok(())
    }

    pub fn update_target_profile(&self, target: &Target) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE targets SET
                username = ?1,
                full_name = ?2,
                biography = ?3,
                is_private = ?4,
                followed_by_viewer = ?5,
                media_count = ?6,
                followers_count = ?7,
                following_count = ?8,
                latest_story_at = ?9,
                profile_pic_path = ?10,
                avatar_hash = ?11,
                profile_hash = ?12,
                status = ?13,
                last_checked_at = ?14,
                last_status_change_at = ?15
             WHERE id = ?16",
            params![
                target.username,
                target.full_name,
                target.biography,
                target.is_private,
                target.followed_by_viewer,
                target.media_count,
                target.followers_count,
                target.following_count,
                target.latest_story_at,
                target.profile_pic_path,
                target.avatar_hash,
                target.profile_hash,
                target.status,
                target.last_checked_at.map(|t| t.to_rfc3339()),
                target.last_status_change_at.map(|t| t.to_rfc3339()),
                target.id,
            ],
        )?;
        Ok(())
    }

    pub fn set_turbo_mode(&self, id: &str, turbo: bool) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE targets SET turbo_mode = ?1 WHERE id = ?2",
            params![turbo, id],
        )?;
        Ok(())
    }

    pub fn set_target_status(&self, id: &str, status: &str) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE targets SET status = ?1 WHERE id = ?2 OR LOWER(username) = LOWER(?2)",
            params![status, id],
        )?;
        Ok(())
    }

    pub fn set_target_interval(&self, id: &str, interval_seconds: i64) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "UPDATE targets SET check_interval_seconds = ?1 WHERE id = ?2 OR LOWER(username) = LOWER(?2)",
            params![interval_seconds.clamp(30, 86400), id],
        )?;
        Ok(())
    }

    pub fn set_target_policies(
        &self,
        id: &str,
        session_policy: Option<&str>,
        api_gateway_policy: Option<&str>,
    ) -> Result<()> {
        let conn = self.lock_conn();
        if let Some(sp) = session_policy {
            conn.execute(
                "UPDATE targets SET session_policy = ?1 WHERE id = ?2 OR LOWER(username) = LOWER(?2)",
                params![sp, id],
            )?;
        }
        if let Some(gp) = api_gateway_policy {
            conn.execute(
                "UPDATE targets SET api_gateway_policy = ?1 WHERE id = ?2 OR LOWER(username) = LOWER(?2)",
                params![gp, id],
            )?;
        }
        Ok(())
    }

    pub fn delete_target(&self, id_or_username: &str) -> Result<()> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare("SELECT id, username FROM targets WHERE id = ?1 OR LOWER(username) = LOWER(?1) LIMIT 1")?;
        let maybe_target = stmt.query_row(params![id_or_username], |row| {
            let id: String = row.get(0)?;
            let username: String = row.get(1)?;
            Ok((id, username))
        });

        if let Ok((id, username)) = maybe_target {
            conn.execute("DELETE FROM targets WHERE id = ?1 OR LOWER(username) = LOWER(?2)", params![id, username])?;
            let _ = conn.execute("DELETE FROM change_logs WHERE target_id = ?1 OR LOWER(target_id) = LOWER(?2)", params![id, username]);
            let _ = conn.execute("DELETE FROM archived_media WHERE target_id = ?1 OR LOWER(target_id) = LOWER(?2)", params![id, username]);
            let _ = conn.execute("DELETE FROM notifications WHERE target_id = ?1 OR LOWER(username) = LOWER(?2)", params![id, username]);
            let _ = conn.execute("DELETE FROM comment_trackers WHERE target_id = ?1", params![id]);
        } else {
            conn.execute("DELETE FROM targets WHERE id = ?1 OR LOWER(username) = LOWER(?1)", params![id_or_username])?;
            let _ = conn.execute("DELETE FROM change_logs WHERE target_id = ?1", params![id_or_username]);
            let _ = conn.execute("DELETE FROM archived_media WHERE target_id = ?1", params![id_or_username]);
            let _ = conn.execute("DELETE FROM notifications WHERE target_id = ?1 OR LOWER(username) = LOWER(?1)", params![id_or_username]);
            let _ = conn.execute("DELETE FROM comment_trackers WHERE target_id = ?1", params![id_or_username]);
        }
        Ok(())
    }

    // --- Change Logs ---

    pub fn log_change(
        &self,
        target_id: &str,
        event_type: &str,
        old_val: &str,
        new_val: &str,
    ) -> Result<()> {
        let conn = self.lock_conn();
        let now = Utc::now().to_rfc3339();
        conn.execute(
            "INSERT INTO change_logs (target_id, event_type, old_value, new_value, timestamp)
             VALUES (?1, ?2, ?3, ?4, ?5)",
            params![target_id, event_type, old_val, new_val, now],
        )?;
        Ok(())
    }

    pub fn add_change_log(
        &self,
        target_id: &str,
        event_type: &str,
        old_val: &str,
        new_val: &str,
    ) -> Result<()> {
        self.log_change(target_id, event_type, old_val, new_val)
    }

    pub fn get_change_logs(&self, target_id: &str) -> Result<Vec<ChangeLog>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, target_id, event_type, old_value, new_value, timestamp
             FROM change_logs WHERE target_id = ?1 ORDER BY id DESC",
        )?;

        let rows = stmt.query_map(params![target_id], |row| {
            Ok(ChangeLog {
                id: row.get(0)?,
                target_id: row.get(1)?,
                event_type: row.get(2)?,
                old_value: row.get(3)?,
                new_value: row.get(4)?,
                timestamp: DateTime::parse_from_rfc3339(&row.get::<_, String>(5)?)
                    .map(|dt| dt.with_timezone(&Utc))
                    .unwrap_or_else(|_| Utc::now()),
            })
        })?;

        let mut logs = Vec::new();
        for r in rows {
            logs.push(r?);
        }
        Ok(logs)
    }

    // --- Archived Media ---


    pub fn replace_relationships(
        &self,
        target_id: &str,
        relation_type: &str,
        users: &[RelationshipUser],
    ) -> Result<()> {
        let mut conn = self.lock_conn();
        let tx = conn.transaction()?;
        tx.execute(
            "DELETE FROM target_relationships WHERE target_id = ?1 AND relation_type = ?2",
            params![target_id, relation_type],
        )?;
        let now = Utc::now().to_rfc3339();
        {
            let mut stmt = tx.prepare(
                "INSERT OR REPLACE INTO target_relationships (
                    target_id, relation_type, user_id, username, full_name, profile_pic_url, is_private, updated_at
                 ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
            )?;
            for u in users {
                stmt.execute(params![
                    target_id,
                    relation_type,
                    u.id,
                    u.username,
                    u.full_name,
                    u.profile_pic_url,
                    u.is_private,
                    now,
                ])?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    pub fn list_relationships(
        &self,
        target_id: &str,
        relation_type: &str,
    ) -> Result<Vec<RelationshipUser>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT user_id, username, full_name, profile_pic_url, is_private
             FROM target_relationships
             WHERE target_id = ?1 AND relation_type = ?2
             ORDER BY username COLLATE NOCASE ASC",
        )?;
        let rows = stmt.query_map(params![target_id, relation_type], |row| {
            Ok(RelationshipUser {
                id: row.get(0)?,
                username: row.get(1)?,
                full_name: row.get(2)?,
                profile_pic_url: row.get(3)?,
                is_private: row.get(4)?,
            })
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn insert_follower_audit(
        &self,
        target_id: &str,
        event_type: &str,
        user: &RelationshipUser,
    ) -> Result<()> {
        let conn = self.lock_conn();
        let now = Utc::now().to_rfc3339();
        conn.execute(
            "INSERT INTO follower_audits (target_id, event_type, username, full_name, profile_pic_url, timestamp)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
            params![
                target_id,
                event_type,
                user.username,
                user.full_name,
                user.profile_pic_url,
                now,
            ],
        )?;
        Ok(())
    }

    pub fn list_follower_audits(&self, target_id: &str) -> Result<Vec<FollowerAudit>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare(
            "SELECT id, target_id, event_type, username, full_name, profile_pic_url, timestamp
             FROM follower_audits WHERE target_id = ?1 ORDER BY id DESC LIMIT 300",
        )?;
        let rows = stmt.query_map(params![target_id], |row| {
            Ok(FollowerAudit {
                id: row.get(0)?,
                target_id: row.get(1)?,
                event_type: row.get(2)?,
                username: row.get(3)?,
                full_name: row.get(4)?,
                profile_pic_url: row.get(5)?,
                timestamp: DateTime::parse_from_rfc3339(&row.get::<_, String>(6)?)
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

    // --- Follower History ---

    pub fn record_follower_history(
        &self,
        target_id: &str,
        followers_count: i64,
        following_count: i64,
        media_count: i64,
    ) -> Result<()> {
        let conn = self.lock_conn();
        let now = Utc::now().to_rfc3339();
        conn.execute(
            "INSERT INTO follower_history (target_id, followers_count, following_count, media_count, recorded_at)
             VALUES (?1, ?2, ?3, ?4, ?5)",
            params![target_id, followers_count, following_count, media_count, now],
        )?;
        Ok(())
    }

    pub fn list_follower_history(
        &self,
        target_id: &str,
        since_iso: Option<&str>,
    ) -> Result<Vec<FollowerHistoryPoint>> {
        let conn = self.lock_conn();
        let map_row = |row: &rusqlite::Row| {
            Ok(FollowerHistoryPoint {
                id: row.get(0)?,
                target_id: row.get(1)?,
                followers_count: row.get(2)?,
                following_count: row.get(3)?,
                media_count: row.get(4)?,
                recorded_at: DateTime::parse_from_rfc3339(&row.get::<_, String>(5)?)
                    .map(|dt| dt.with_timezone(&Utc))
                    .unwrap_or_else(|_| Utc::now()),
            })
        };
        let mut out = Vec::new();
        if let Some(since) = since_iso {
            let mut stmt = conn.prepare(
                "SELECT id, target_id, followers_count, following_count, media_count, recorded_at
                 FROM follower_history WHERE target_id = ?1 AND recorded_at >= ?2 ORDER BY id ASC LIMIT 500",
            )?;
            let rows = stmt.query_map(params![target_id, since], map_row)?;
            for r in rows {
                out.push(r?);
            }
        } else {
            let mut stmt = conn.prepare(
                "SELECT id, target_id, followers_count, following_count, media_count, recorded_at
                 FROM follower_history WHERE target_id = ?1 ORDER BY id ASC LIMIT 500",
            )?;
            let rows = stmt.query_map(params![target_id], map_row)?;
            for r in rows {
                out.push(r?);
            }
        }
        Ok(out)
    }

    // --- Carousel Media Assets ---


    pub fn delete_relationships_by_target(&self, target_id: &str) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute("DELETE FROM target_relationships WHERE target_id = ?1", params![target_id])?;
        conn.execute("DELETE FROM follower_audits WHERE target_id = ?1", params![target_id])?;
        Ok(())
    }

}
