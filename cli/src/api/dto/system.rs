use serde::{Deserialize, Serialize};
use serde_json::Value;

use super::default_true;
use super::GatewaySnapshot;

fn default_timeout() -> i64 {
    15
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct HealthResponse {
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub app: String,
    #[serde(default)]
    pub version: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct AuthStatus {
    #[serde(default)]
    pub enabled: bool,
    #[serde(default)]
    pub locked: bool,
    #[serde(default = "default_timeout")]
    pub timeout_minutes: i64,
    #[serde(default)]
    pub vault_isolated: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct AuthUnlockResponse {
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub enabled: bool,
    #[serde(default)]
    pub locked: bool,
    #[serde(default = "default_timeout")]
    pub timeout_minutes: i64,
    #[serde(default)]
    pub token: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct DownloadItem {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub shortcode: String,
    #[serde(default)]
    pub media_type: String,
    #[serde(default)]
    pub relative_file_path: String,
    #[serde(default)]
    pub caption: String,
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub progress: u8,
    #[serde(default)]
    pub file_size_bytes: i64,
    #[serde(default)]
    pub speed_bps: i64,
    #[serde(default)]
    pub provider: Option<String>,
    #[serde(default)]
    pub error: Option<String>,
    #[serde(default)]
    pub updated_at: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct DownloadSummary {
    #[serde(default)]
    pub active: usize,
    #[serde(default)]
    pub queued: usize,
    #[serde(default)]
    pub paused: usize,
    #[serde(default)]
    pub completed: usize,
    #[serde(default)]
    pub failed: usize,
    #[serde(default)]
    pub total_speed_bps: i64,
    #[serde(default)]
    pub paused_all: bool,
    #[serde(default)]
    pub workers: usize,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct DownloadsSnapshot {
    #[serde(default)]
    pub items: Vec<DownloadItem>,
    #[serde(default)]
    pub summary: DownloadSummary,
    #[serde(default)]
    pub archiving_targets: Vec<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct NotificationRecord {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub event_type: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub body: String,
    #[serde(default)]
    pub is_read: bool,
    #[serde(default)]
    pub timestamp: String,
    #[serde(default)]
    pub media_thumbnail: Option<String>,
    #[serde(default)]
    pub media_type: Option<String>,
    #[serde(default)]
    pub ref_id: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct NotificationsResponse {
    #[serde(default)]
    pub notifications: Vec<NotificationRecord>,
    #[serde(default)]
    pub unread_count: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct NotificationRule {
    pub scope_key: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default = "default_true")]
    pub privacy_change: bool,
    #[serde(default = "default_true")]
    pub bio_change: bool,
    #[serde(default = "default_true")]
    pub avatar_change: bool,
    #[serde(default = "default_true")]
    pub post_count_change: bool,
    #[serde(default = "default_true")]
    pub post_vanished: bool,
    #[serde(default = "default_true")]
    pub story_added: bool,
    #[serde(default = "default_true")]
    pub followers_change: bool,
    #[serde(default = "default_true")]
    pub following_change: bool,
    #[serde(default)]
    pub quiet_start: Option<String>,
    #[serde(default)]
    pub quiet_end: Option<String>,
}

impl Default for NotificationRule {
    fn default() -> Self {
        Self {
            scope_key: "global".to_string(),
            enabled: true,
            privacy_change: true,
            bio_change: true,
            avatar_change: true,
            post_count_change: true,
            post_vanished: true,
            story_added: true,
            followers_change: true,
            following_change: true,
            quiet_start: None,
            quiet_end: None,
        }
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct TargetStorageBreakdown {
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub total_bytes: u64,
    #[serde(default)]
    pub posts_bytes: u64,
    #[serde(default)]
    pub reels_bytes: u64,
    #[serde(default)]
    pub stories_bytes: u64,
    #[serde(default)]
    pub highlights_bytes: u64,
    #[serde(default)]
    pub avatars_bytes: u64,
    #[serde(default)]
    pub file_count: usize,
    #[serde(default)]
    pub comments_count: i64,
    #[serde(default)]
    pub reposts_count: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct StorageOverview {
    #[serde(default)]
    pub total_bytes: u64,
    #[serde(default)]
    pub db_bytes: u64,
    #[serde(default)]
    pub logs_bytes: u64,
    #[serde(default)]
    pub archives_bytes: u64,
    #[serde(default)]
    pub repost_cache_bytes: u64,
    #[serde(default)]
    pub comment_cache_bytes: u64,
    #[serde(default)]
    pub comment_cache_files: usize,
    #[serde(default)]
    pub orphan_bytes: u64,
    #[serde(default)]
    pub orphan_dirs: usize,
    #[serde(default)]
    pub vault_isolated: bool,
    #[serde(default)]
    pub vault_nomedia: bool,
    #[serde(default)]
    pub targets: Vec<TargetStorageBreakdown>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ProviderHealth {
    #[serde(default)]
    pub provider_id: String,
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub consecutive_failures: i64,
    #[serde(default)]
    pub cooldown_until: i64,
    #[serde(default)]
    pub success_count: i64,
    #[serde(default)]
    pub failure_count: i64,
    #[serde(default)]
    pub last_error: Option<String>,
    #[serde(default)]
    pub updated_at: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct SettingsSnapshot {
    #[serde(default)]
    pub enable_termux_api: bool,
    #[serde(default)]
    pub telegram_bot_token: String,
    #[serde(default)]
    pub telegram_chat_id: String,
    #[serde(default)]
    pub notification_language: String,
    #[serde(default)]
    pub has_session_cookie: bool,
    #[serde(default)]
    pub pool_mode: String,
    #[serde(default)]
    pub pool_fixed_threshold: i64,
    #[serde(default)]
    pub pool_percent_threshold: f64,
    #[serde(default)]
    pub pool_digest_minutes: i64,
    #[serde(default)]
    pub pool_cooldown_minutes: i64,
    #[serde(default)]
    pub pool_anti_flicker: bool,
    #[serde(default)]
    pub pool_spike_alert: bool,
    #[serde(default)]
    pub pool_apply_following: bool,
    #[serde(default)]
    pub pool_suppress_logs: bool,
    #[serde(default)]
    pub list_completeness_guard: bool,
    #[serde(default)]
    pub archiver_speed_preset: String,
    #[serde(default)]
    pub download_workers: i64,
    #[serde(default)]
    pub max_posts_sync_limit: i64,
    #[serde(default)]
    pub yt_dlp_enabled: bool,
    #[serde(default)]
    pub yt_dlp_quality: String,
    #[serde(default)]
    pub auto_download_media: bool,
    #[serde(default)]
    pub yt_dlp_available: bool,
    #[serde(default)]
    pub reposts_enabled: bool,
    #[serde(default)]
    pub reposts_reuse_archives: bool,
    #[serde(default)]
    pub reposts_cache_on_open: bool,
    #[serde(default)]
    pub reposts_cache_max_mb: i64,
    #[serde(default)]
    pub reposts_cache_retention_days: i64,
    #[serde(default)]
    pub reposts_notify_new: bool,
    #[serde(default)]
    pub reposts_notify_vanished: bool,
    #[serde(default)]
    pub log_max_entries: i64,
    #[serde(default)]
    pub log_min_level: String,
    #[serde(default)]
    pub comment_archive_concurrency: i64,
    #[serde(default)]
    pub comment_archive_max_per_post: i64,
    #[serde(default)]
    pub relay_gateway: GatewaySnapshot,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct DevLogEntry {
    #[serde(default)]
    pub id: u64,
    #[serde(default)]
    pub timestamp: String,
    #[serde(default)]
    pub level: String,
    #[serde(default)]
    pub tag: String,
    #[serde(default)]
    pub message: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct DevLogsConfig {
    #[serde(default)]
    pub max_entries: usize,
    #[serde(default)]
    pub min_level: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct DevLogsResponse {
    #[serde(default)]
    pub logs: Vec<DevLogEntry>,
    #[serde(default)]
    pub count: usize,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default)]
    pub config: DevLogsConfig,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct UpdateCheckInfo {
    #[serde(default)]
    pub current_version: String,
    #[serde(default)]
    pub current_version_code: i32,
    #[serde(default)]
    pub latest_tag: String,
    #[serde(default)]
    pub latest_version: String,
    #[serde(default)]
    pub latest_version_code: i32,
    #[serde(default)]
    pub update_available: bool,
    #[serde(default)]
    pub channel: String,
    #[serde(default)]
    pub published_at: String,
    #[serde(default)]
    pub release_url: String,
    #[serde(default)]
    pub changelog_az: String,
    #[serde(default)]
    pub changelog_en: String,
    #[serde(default)]
    pub changelog_ru: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct BackupImportReport {
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub added_targets: usize,
    #[serde(default)]
    pub updated_targets: usize,
    #[serde(default)]
    pub skipped_targets: usize,
    #[serde(default)]
    pub imported_settings: usize,
    #[serde(default)]
    pub imported_rules: usize,
    #[serde(default)]
    pub warnings: Vec<String>,
    #[serde(flatten)]
    pub extra: serde_json::Map<String, Value>,
}
