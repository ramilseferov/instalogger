pub mod activity;
pub use activity::{
    ActivityCategoryCounts, ActivityDayCell, ActivityHeatmapResponse, ActivityHeatmapSummary,
};
mod comments;
mod media;
mod notifications;
mod reposts;
mod targets;

use anyhow::{Context, Result};
use rusqlite::{params, Connection, OptionalExtension};
use std::sync::{Arc, Mutex, MutexGuard};

#[derive(Clone)]
pub struct Database {
    pub(crate) conn: Arc<Mutex<Connection>>,
}

impl Database {
    pub(crate) fn lock_conn(&self) -> MutexGuard<'_, Connection> {
        self.conn.lock().unwrap_or_else(|e| e.into_inner())
    }

    pub fn init(path: &str) -> Result<Self> {
        let conn = if path == ":memory:" {
            Connection::open_in_memory()?
        } else {
            Connection::open(path)
                .with_context(|| format!("Failed to open SQLite database at {}", path))?
        };

        // WAL mode and pragma configuration
        if path != ":memory:" {
            conn.execute_batch(
                "PRAGMA journal_mode = WAL;
                 PRAGMA synchronous = NORMAL;
                 PRAGMA foreign_keys = ON;
                 PRAGMA busy_timeout = 5000;",
            )?;
        } else {
            conn.execute_batch(
                "PRAGMA foreign_keys = ON;
                 PRAGMA busy_timeout = 5000;",
            )?;
        }

        let db = Database {
            conn: Arc::new(Mutex::new(conn)),
        };

        db.create_tables()?;
        Ok(db)
    }

    fn create_tables(&self) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute_batch(
            "CREATE TABLE IF NOT EXISTS targets (
                id TEXT PRIMARY KEY,
                username TEXT NOT NULL,
                full_name TEXT NOT NULL DEFAULT '',
                biography TEXT NOT NULL DEFAULT '',
                is_private BOOLEAN NOT NULL DEFAULT 0,
                followed_by_viewer BOOLEAN NOT NULL DEFAULT 0,
                media_count INTEGER NOT NULL DEFAULT 0,
                followers_count INTEGER NOT NULL DEFAULT 0,
                following_count INTEGER NOT NULL DEFAULT 0,
                latest_story_at INTEGER NOT NULL DEFAULT 0,
                profile_pic_path TEXT,
                avatar_hash TEXT,
                profile_hash TEXT,
                status TEXT NOT NULL DEFAULT 'active',
                turbo_mode BOOLEAN NOT NULL DEFAULT 0,
                check_interval_seconds INTEGER NOT NULL DEFAULT 300,
                session_policy TEXT NOT NULL DEFAULT 'auto',
                api_gateway_policy TEXT NOT NULL DEFAULT 'global',
                last_checked_at TEXT,
                last_status_change_at TEXT,
                created_at TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS change_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                target_id TEXT NOT NULL,
                event_type TEXT NOT NULL,
                old_value TEXT NOT NULL,
                new_value TEXT NOT NULL,
                timestamp TEXT NOT NULL,
                FOREIGN KEY (target_id) REFERENCES targets(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS archived_media (
                id TEXT PRIMARY KEY,
                target_id TEXT NOT NULL,
                media_type TEXT NOT NULL,
                highlight_title TEXT,
                caption TEXT,
                cdn_url TEXT NOT NULL,
                relative_file_path TEXT NOT NULL,
                file_size_bytes INTEGER NOT NULL DEFAULT 0,
                posted_at TEXT NOT NULL,
                download_status TEXT NOT NULL DEFAULT 'pending',
                downloaded_at TEXT,
                is_vanished BOOLEAN NOT NULL DEFAULT 0,
                vanished_at TEXT,
                FOREIGN KEY (target_id) REFERENCES targets(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS system_settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS target_relationships (
                target_id TEXT NOT NULL,
                relation_type TEXT NOT NULL,
                user_id TEXT NOT NULL DEFAULT '',
                username TEXT NOT NULL,
                full_name TEXT NOT NULL DEFAULT '',
                profile_pic_url TEXT NOT NULL DEFAULT '',
                is_private BOOLEAN NOT NULL DEFAULT 0,
                updated_at TEXT NOT NULL,
                PRIMARY KEY (target_id, relation_type, username),
                FOREIGN KEY (target_id) REFERENCES targets(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS follower_audits (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                target_id TEXT NOT NULL,
                event_type TEXT NOT NULL,
                username TEXT NOT NULL,
                full_name TEXT NOT NULL DEFAULT '',
                profile_pic_url TEXT NOT NULL DEFAULT '',
                timestamp TEXT NOT NULL,
                FOREIGN KEY (target_id) REFERENCES targets(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS follower_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                target_id TEXT NOT NULL,
                followers_count INTEGER NOT NULL DEFAULT 0,
                following_count INTEGER NOT NULL DEFAULT 0,
                media_count INTEGER NOT NULL DEFAULT 0,
                recorded_at TEXT NOT NULL,
                FOREIGN KEY (target_id) REFERENCES targets(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS media_assets (
                id TEXT PRIMARY KEY,
                media_id TEXT NOT NULL,
                target_id TEXT NOT NULL,
                position INTEGER NOT NULL DEFAULT 0,
                media_type TEXT NOT NULL DEFAULT 'image',
                cdn_url TEXT NOT NULL DEFAULT '',
                relative_file_path TEXT NOT NULL DEFAULT '',
                file_size_bytes INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY (target_id) REFERENCES targets(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS post_comments (
                id TEXT PRIMARY KEY,
                post_id TEXT NOT NULL,
                target_id TEXT NOT NULL,
                parent_comment_id TEXT,
                author_username TEXT NOT NULL,
                author_full_name TEXT NOT NULL DEFAULT '',
                is_verified BOOLEAN NOT NULL DEFAULT 0,
                text TEXT NOT NULL,
                like_count INTEGER NOT NULL DEFAULT 0,
                reply_count INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL,
                collection_status TEXT NOT NULL DEFAULT 'complete',
                FOREIGN KEY (target_id) REFERENCES targets(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS provider_health (
                provider_id TEXT PRIMARY KEY,
                status TEXT NOT NULL DEFAULT 'healthy',
                consecutive_failures INTEGER NOT NULL DEFAULT 0,
                cooldown_until INTEGER NOT NULL DEFAULT 0,
                success_count INTEGER NOT NULL DEFAULT 0,
                failure_count INTEGER NOT NULL DEFAULT 0,
                last_error TEXT,
                updated_at TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS notifications (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                target_id TEXT NOT NULL DEFAULT '',
                username TEXT NOT NULL DEFAULT '',
                event_type TEXT NOT NULL DEFAULT 'info',
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                is_read BOOLEAN NOT NULL DEFAULT 0,
                timestamp TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS notification_rules (
                scope_key TEXT PRIMARY KEY,
                enabled BOOLEAN NOT NULL DEFAULT 1,
                privacy_change BOOLEAN NOT NULL DEFAULT 1,
                bio_change BOOLEAN NOT NULL DEFAULT 1,
                avatar_change BOOLEAN NOT NULL DEFAULT 1,
                post_count_change BOOLEAN NOT NULL DEFAULT 1,
                post_vanished BOOLEAN NOT NULL DEFAULT 1,
                story_added BOOLEAN NOT NULL DEFAULT 1,
                followers_change BOOLEAN NOT NULL DEFAULT 1,
                following_change BOOLEAN NOT NULL DEFAULT 1,
                quiet_start TEXT,
                quiet_end TEXT
            );

            CREATE TABLE IF NOT EXISTS target_reposts (
                id TEXT PRIMARY KEY,
                target_id TEXT NOT NULL,
                target_username TEXT NOT NULL,
                original_shortcode TEXT NOT NULL,
                original_media_id TEXT,
                original_author_username TEXT NOT NULL DEFAULT '',
                original_author_full_name TEXT NOT NULL DEFAULT '',
                media_type TEXT NOT NULL DEFAULT 'image',
                caption TEXT NOT NULL DEFAULT '',
                thumbnail_url TEXT NOT NULL DEFAULT '',
                is_own_post BOOLEAN NOT NULL DEFAULT 0,
                reposted_at INTEGER NOT NULL DEFAULT 0,
                first_seen_at INTEGER NOT NULL DEFAULT 0,
                last_seen_at INTEGER NOT NULL DEFAULT 0,
                is_vanished BOOLEAN NOT NULL DEFAULT 0,
                vanished_at INTEGER,
                cache_relative_path TEXT,
                cache_size_bytes INTEGER NOT NULL DEFAULT 0,
                last_accessed_at INTEGER,
                FOREIGN KEY (target_id) REFERENCES targets(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS comment_media_assets (
                dedup_key TEXT PRIMARY KEY,
                media_type TEXT NOT NULL DEFAULT 'gif',
                remote_url TEXT NOT NULL,
                preview_url TEXT,
                title TEXT,
                width INTEGER NOT NULL DEFAULT 0,
                height INTEGER NOT NULL DEFAULT 0,
                cache_relative_path TEXT,
                cache_size_bytes INTEGER NOT NULL DEFAULT 0,
                last_accessed_at INTEGER
            );

            CREATE TABLE IF NOT EXISTS comment_trackers (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                target_id TEXT,
                tracked_username TEXT NOT NULL,
                note TEXT NOT NULL DEFAULT '',
                enabled BOOLEAN NOT NULL DEFAULT 1,
                created_at TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS network_proxies (
                id TEXT PRIMARY KEY,
                label TEXT NOT NULL DEFAULT '',
                protocol TEXT NOT NULL DEFAULT 'socks5h',
                host TEXT NOT NULL,
                port INTEGER NOT NULL,
                username_enc TEXT,
                password_enc TEXT,
                enabled BOOLEAN NOT NULL DEFAULT 1,
                status TEXT NOT NULL DEFAULT 'untested',
                latency_ms INTEGER NOT NULL DEFAULT 0,
                exit_ip TEXT,
                exit_country TEXT,
                consecutive_failures INTEGER NOT NULL DEFAULT 0,
                cooldown_until INTEGER NOT NULL DEFAULT 0,
                last_tested_at INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS relay_cache (
                cache_key TEXT PRIMARY KEY,
                provider TEXT NOT NULL,
                payload_json TEXT NOT NULL,
                expires_at INTEGER NOT NULL
            );

            CREATE INDEX IF NOT EXISTS idx_change_logs_target ON change_logs(target_id, timestamp DESC);
            CREATE INDEX IF NOT EXISTS idx_archived_media_target ON archived_media(target_id, posted_at DESC);
            CREATE INDEX IF NOT EXISTS idx_archived_media_type ON archived_media(target_id, media_type);
            CREATE INDEX IF NOT EXISTS idx_archived_media_vanished ON archived_media(target_id, is_vanished);
            CREATE INDEX IF NOT EXISTS idx_relationships_target ON target_relationships(target_id, relation_type);
            CREATE INDEX IF NOT EXISTS idx_follower_audits_target ON follower_audits(target_id, id DESC);
            CREATE INDEX IF NOT EXISTS idx_follower_history_target ON follower_history(target_id, recorded_at ASC);
            CREATE INDEX IF NOT EXISTS idx_media_assets_media ON media_assets(media_id, position ASC);
            CREATE INDEX IF NOT EXISTS idx_post_comments_post ON post_comments(post_id, like_count DESC);
            CREATE INDEX IF NOT EXISTS idx_notifications_ts ON notifications(id DESC);
            CREATE INDEX IF NOT EXISTS idx_target_reposts_target ON target_reposts(target_id, is_vanished, reposted_at DESC);
            CREATE INDEX IF NOT EXISTS idx_target_reposts_shortcode ON target_reposts(original_shortcode);
            CREATE INDEX IF NOT EXISTS idx_target_reposts_cache_lru ON target_reposts(last_accessed_at ASC);
            CREATE INDEX IF NOT EXISTS idx_comment_media_lru ON comment_media_assets(last_accessed_at ASC);
            CREATE INDEX IF NOT EXISTS idx_comment_trackers_user ON comment_trackers(tracked_username);
            CREATE INDEX IF NOT EXISTS idx_relay_cache_expires ON relay_cache(expires_at ASC);",
        )?;
        let _ = conn.execute("ALTER TABLE targets ADD COLUMN avatar_hash TEXT", []);
        let _ = conn.execute("ALTER TABLE targets ADD COLUMN profile_hash TEXT", []);
        let _ = conn.execute("ALTER TABLE targets ADD COLUMN followers_count INTEGER NOT NULL DEFAULT 0", []);
        let _ = conn.execute("ALTER TABLE targets ADD COLUMN following_count INTEGER NOT NULL DEFAULT 0", []);
        let _ = conn.execute("ALTER TABLE targets ADD COLUMN latest_story_at INTEGER NOT NULL DEFAULT 0", []);
        let _ = conn.execute("ALTER TABLE targets ADD COLUMN session_policy TEXT NOT NULL DEFAULT 'auto'", []);
        let _ = conn.execute("ALTER TABLE targets ADD COLUMN api_gateway_policy TEXT NOT NULL DEFAULT 'global'", []);
        let _ = conn.execute("ALTER TABLE post_comments ADD COLUMN media_key TEXT", []);
        let _ = conn.execute("ALTER TABLE post_comments ADD COLUMN media_type TEXT", []);
        let _ = conn.execute("ALTER TABLE post_comments ADD COLUMN media_url TEXT", []);
        let _ = conn.execute("ALTER TABLE post_comments ADD COLUMN media_preview_url TEXT", []);
        let _ = conn.execute("ALTER TABLE post_comments ADD COLUMN media_width INTEGER NOT NULL DEFAULT 0", []);
        let _ = conn.execute("ALTER TABLE post_comments ADD COLUMN media_height INTEGER NOT NULL DEFAULT 0", []);
        let _ = conn.execute("ALTER TABLE post_comments ADD COLUMN media_title TEXT", []);
        let _ = conn.execute("ALTER TABLE post_comments ADD COLUMN is_deleted BOOLEAN NOT NULL DEFAULT 0", []);
        let _ = conn.execute("ALTER TABLE post_comments ADD COLUMN deleted_at TEXT", []);
        let _ = conn.execute("ALTER TABLE post_comments ADD COLUMN first_seen_at TEXT", []);
        let _ = conn.execute("ALTER TABLE post_comments ADD COLUMN last_seen_at TEXT", []);
        let _ = conn.execute("ALTER TABLE targets ADD COLUMN account_joined_date TEXT", []);
        let _ = conn.execute("ALTER TABLE targets ADD COLUMN account_country TEXT", []);
        let _ = conn.execute("ALTER TABLE targets ADD COLUMN is_verified BOOLEAN NOT NULL DEFAULT 0", []);
        let _ = conn.execute("ALTER TABLE targets ADD COLUMN account_about_checked_at INTEGER NOT NULL DEFAULT 0", []);
        let _ = conn.execute("ALTER TABLE notifications ADD COLUMN media_thumbnail TEXT", []);
        let _ = conn.execute("ALTER TABLE notifications ADD COLUMN media_type TEXT", []);
        let _ = conn.execute("ALTER TABLE notifications ADD COLUMN ref_id TEXT", []);
        Ok(())
    }

    // --- Target CRUD ---


    pub fn get_setting(&self, key: &str) -> Result<Option<String>> {
        let conn = self.lock_conn();
        let mut stmt = conn.prepare("SELECT value FROM system_settings WHERE key = ?1")?;
        let val = stmt
            .query_row(params![key], |row| row.get(0))
            .optional()?;
        Ok(val)
    }

    pub fn initialize_dashboard_pin(&self, hash: &str) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute("INSERT INTO system_settings (key,value) VALUES ('dashboard_pin_hash',?1)
            ON CONFLICT(key) DO UPDATE SET value=excluded.value WHERE system_settings.value=''", params![hash])?;
        Ok(())
    }

    pub fn update_dashboard_pin(&self, hash: &str, minutes: i64) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "INSERT INTO system_settings (key,value) VALUES
             ('dashboard_pin_hash',?1),('dashboard_lock_timeout',?2)
             ON CONFLICT(key) DO UPDATE SET value=excluded.value",
            params![hash, minutes.to_string()],
        )?;
        Ok(())
    }

    pub fn update_dashboard_lock_timeout(&self, minutes: i64) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "INSERT INTO system_settings (key,value) VALUES ('dashboard_lock_timeout',?1)
             ON CONFLICT(key) DO UPDATE SET value=excluded.value",
            params![minutes.to_string()],
        )?;
        Ok(())
    }

    pub fn clear_dashboard_pin(&self) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "INSERT INTO system_settings (key,value) VALUES ('dashboard_pin_hash','')
             ON CONFLICT(key) DO UPDATE SET value=''",
            [],
        )?;
        Ok(())
    }

    pub fn set_setting(&self, key: &str, value: &str) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute(
            "INSERT INTO system_settings (key, value) VALUES (?1, ?2)
             ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            params![key, value],
        )?;
        Ok(())
    }

    pub fn delete_setting(&self, key: &str) -> Result<()> {
        let conn = self.lock_conn();
        conn.execute("DELETE FROM system_settings WHERE key = ?1", params![key])?;
        Ok(())
    }

    // --- Relationships & Follower Audits ---

}
