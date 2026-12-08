use serde::{Deserialize, Serialize};
use serde_json::Value;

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

fn default_timeout() -> i64 {
    15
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
pub struct Target {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub full_name: String,
    #[serde(default)]
    pub biography: String,
    #[serde(default)]
    pub is_private: bool,
    #[serde(default)]
    pub followed_by_viewer: bool,
    #[serde(default)]
    pub media_count: i64,
    #[serde(default)]
    pub followers_count: i64,
    #[serde(default)]
    pub following_count: i64,
    #[serde(default)]
    pub latest_story_at: i64,
    #[serde(default)]
    pub profile_pic_path: Option<String>,
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub turbo_mode: bool,
    #[serde(default)]
    pub check_interval_seconds: i64,
    #[serde(default)]
    pub session_policy: String,
    #[serde(default)]
    pub api_gateway_policy: String,
    #[serde(default)]
    pub last_checked_at: Option<String>,
    #[serde(default)]
    pub last_status_change_at: Option<String>,
    #[serde(default)]
    pub created_at: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct TargetPoolConfig {
    #[serde(default = "default_global")]
    pub override_mode: String,
    #[serde(default = "default_threshold")]
    pub custom_threshold: i64,
    #[serde(default = "default_percent")]
    pub custom_percent: f64,
    #[serde(default = "default_neg_one")]
    pub custom_digest_minutes: i64,
    #[serde(default = "default_neg_one")]
    pub custom_cooldown_minutes: i64,
    #[serde(default)]
    pub last_flushed_at: Option<String>,
}

fn default_global() -> String {
    "GLOBAL".into()
}
fn default_threshold() -> i64 {
    50
}
fn default_percent() -> f64 {
    0.5
}
fn default_neg_one() -> i64 {
    -1
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ChangeLog {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub event_type: String,
    #[serde(default)]
    pub old_value: String,
    #[serde(default)]
    pub new_value: String,
    #[serde(default)]
    pub timestamp: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct FollowerHistoryPoint {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub followers_count: i64,
    #[serde(default)]
    pub following_count: i64,
    #[serde(default)]
    pub media_count: i64,
    #[serde(default)]
    pub recorded_at: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ArchivedMedia {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub media_type: String,
    #[serde(default)]
    pub highlight_title: Option<String>,
    #[serde(default)]
    pub caption: Option<String>,
    #[serde(default)]
    pub cdn_url: String,
    #[serde(default)]
    pub relative_file_path: String,
    #[serde(default)]
    pub file_size_bytes: i64,
    #[serde(default)]
    pub posted_at: String,
    #[serde(default)]
    pub download_status: String,
    #[serde(default)]
    pub downloaded_at: Option<String>,
    #[serde(default)]
    pub is_vanished: bool,
    #[serde(default)]
    pub vanished_at: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct MediaAsset {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub media_id: String,
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub position: i64,
    #[serde(default)]
    pub media_type: String,
    #[serde(default)]
    pub cdn_url: String,
    #[serde(default)]
    pub relative_file_path: String,
    #[serde(default)]
    pub file_size_bytes: i64,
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

fn default_true() -> bool {
    true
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
pub struct RelationshipUser {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub full_name: String,
    #[serde(default)]
    pub is_private: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct FollowerAudit {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub event_type: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub full_name: String,
    #[serde(default)]
    pub timestamp: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct RelationshipsResponse {
    #[serde(default)]
    pub followers: Vec<RelationshipUser>,
    #[serde(default)]
    pub following: Vec<RelationshipUser>,
    #[serde(default)]
    pub audits: Vec<FollowerAudit>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct PostComment {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub post_id: String,
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub parent_comment_id: Option<String>,
    #[serde(default)]
    pub author_username: String,
    #[serde(default)]
    pub author_full_name: String,
    #[serde(default)]
    pub is_verified: bool,
    #[serde(default)]
    pub text: String,
    #[serde(default)]
    pub like_count: i64,
    #[serde(default)]
    pub reply_count: i64,
    #[serde(default)]
    pub created_at: String,
    #[serde(default)]
    pub media_type: Option<String>,
    #[serde(default)]
    pub media_url: Option<String>,
    #[serde(default)]
    pub is_deleted: bool,
    #[serde(default)]
    pub deleted_at: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct BatchArchiveStatus {
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub running: bool,
    #[serde(default)]
    pub cancelled: bool,
    #[serde(default)]
    pub total_posts: usize,
    #[serde(default)]
    pub processed_posts: usize,
    #[serde(default)]
    pub succeeded_posts: usize,
    #[serde(default)]
    pub failed_posts: usize,
    #[serde(default)]
    pub total_comments_collected: usize,
    #[serde(default)]
    pub current_shortcode: Option<String>,
    #[serde(default)]
    pub last_error: Option<String>,
    #[serde(default)]
    pub updated_at: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct CommentTracker {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub target_id: Option<String>,
    #[serde(default)]
    pub tracked_username: String,
    #[serde(default)]
    pub note: String,
    #[serde(default)]
    pub enabled: bool,
    #[serde(default)]
    pub created_at: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct EnrichedRepostItem {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub target_username: String,
    #[serde(default)]
    pub original_shortcode: String,
    #[serde(default)]
    pub original_author_username: String,
    #[serde(default)]
    pub original_author_full_name: String,
    #[serde(default)]
    pub media_type: String,
    #[serde(default)]
    pub caption: String,
    #[serde(default)]
    pub is_own_post: bool,
    #[serde(default)]
    pub is_vanished: bool,
    #[serde(default)]
    pub quick_source: String,
    #[serde(default)]
    pub archive_owner_username: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct RepostCacheStats {
    #[serde(default)]
    pub total_bytes: u64,
    #[serde(default)]
    pub max_bytes: u64,
    #[serde(default)]
    pub max_mb: i64,
    #[serde(default)]
    pub item_count: usize,
    #[serde(default)]
    pub retention_days: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct GatewayFeatures {
    #[serde(default = "default_true")]
    pub stories: bool,
    #[serde(default = "default_true")]
    pub comments: bool,
    #[serde(default = "default_true")]
    pub profiles: bool,
    #[serde(default = "default_true")]
    pub posts: bool,
    #[serde(default = "default_true")]
    pub audience: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct GatewayKeyEntry {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub label: String,
    #[serde(default)]
    pub key_masked: String,
    #[serde(default)]
    pub plan: String,
    #[serde(default)]
    pub monthly_used: i64,
    #[serde(default)]
    pub monthly_limit: i64,
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub cooldown_until: i64,
    #[serde(default)]
    pub last_status: String,
    #[serde(default)]
    pub last_error: Option<String>,
    #[serde(default)]
    pub last_latency_ms: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct GatewaySnapshot {
    #[serde(default)]
    pub has_key: bool,
    #[serde(default)]
    pub key_masked: String,
    #[serde(default)]
    pub keys: Vec<GatewayKeyEntry>,
    #[serde(default)]
    pub active_key_count: usize,
    #[serde(default)]
    pub exhausted_key_count: usize,
    #[serde(default)]
    pub invalid_key_count: usize,
    #[serde(default)]
    pub paused_key_count: usize,
    #[serde(default)]
    pub mode: String,
    #[serde(default)]
    pub plan: String,
    #[serde(default)]
    pub base_url: String,
    #[serde(default)]
    pub monthly_used: i64,
    #[serde(default)]
    pub monthly_limit: i64,
    #[serde(default)]
    pub usage_month: String,
    #[serde(default)]
    pub is_operational: bool,
    #[serde(default)]
    pub features: GatewayFeatures,
    #[serde(default)]
    pub last_status: String,
    #[serde(default)]
    pub last_error: Option<String>,
    #[serde(default)]
    pub last_latency_ms: i64,
    #[serde(default)]
    pub last_checked_at: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct GatewayTestResult {
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub http_code: i64,
    #[serde(default)]
    pub latency_ms: i64,
    #[serde(default)]
    pub message: Option<String>,
    #[serde(default)]
    pub sample_username: Option<String>,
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

// ─── Network Shield ──────────────────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RoutingScope {
    #[serde(default = "default_true")]
    pub instagram_api: bool,
    #[serde(default = "default_true")]
    pub webview: bool,
    #[serde(default)]
    pub media_downloads: bool,
    #[serde(default)]
    pub gateway_and_updates: bool,
}

impl Default for RoutingScope {
    fn default() -> Self {
        Self {
            instagram_api: true,
            webview: true,
            media_downloads: false,
            gateway_and_updates: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct NetworkShieldConfig {
    #[serde(default = "default_direct_mode")]
    pub mode: String,
    #[serde(default = "default_true")]
    pub kill_switch_enabled: bool,
    #[serde(default = "default_true")]
    pub auto_rotate_on_rate_limit: bool,
    #[serde(default = "default_true")]
    pub sticky_session_protection: bool,
    #[serde(default = "default_embedded")]
    pub tor_engine_source: String,
    #[serde(default = "default_loopback")]
    pub external_tor_host: String,
    #[serde(default = "default_tor_port")]
    pub external_tor_port: u16,
    #[serde(default = "default_none_bridge")]
    pub tor_bridge_mode: String,
    #[serde(default)]
    pub custom_bridge_lines: Vec<String>,
    #[serde(default)]
    pub routing_scope: RoutingScope,
    #[serde(default)]
    pub mask_exit_ip: bool,
}

fn default_direct_mode() -> String {
    "direct".to_string()
}
fn default_embedded() -> String {
    "embedded".to_string()
}
fn default_loopback() -> String {
    "127.0.0.1".to_string()
}
fn default_tor_port() -> u16 {
    9050
}
fn default_none_bridge() -> String {
    "none".to_string()
}

impl Default for NetworkShieldConfig {
    fn default() -> Self {
        Self {
            mode: default_direct_mode(),
            kill_switch_enabled: true,
            auto_rotate_on_rate_limit: true,
            sticky_session_protection: true,
            tor_engine_source: default_embedded(),
            external_tor_host: default_loopback(),
            external_tor_port: default_tor_port(),
            tor_bridge_mode: default_none_bridge(),
            custom_bridge_lines: Vec::new(),
            routing_scope: RoutingScope::default(),
            mask_exit_ip: false,
        }
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ProxyNodePublic {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub label: String,
    #[serde(default)]
    pub protocol: String,
    #[serde(default)]
    pub host: String,
    #[serde(default)]
    pub port: u16,
    #[serde(default)]
    pub has_auth: bool,
    #[serde(default)]
    pub safe_uri: String,
    #[serde(default)]
    pub enabled: bool,
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub latency_ms: i64,
    #[serde(default)]
    pub exit_ip: Option<String>,
    #[serde(default)]
    pub exit_country: Option<String>,
    #[serde(default)]
    pub consecutive_failures: i64,
    #[serde(default)]
    pub cooldown_until: i64,
    #[serde(default)]
    pub last_tested_at: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct TorStatusDto {
    #[serde(default)]
    pub state: String,
    #[serde(default)]
    pub bootstrap_percent: u8,
    #[serde(default)]
    pub summary: String,
    #[serde(default)]
    pub socks_host: String,
    #[serde(default)]
    pub socks_port: u16,
    #[serde(default)]
    pub control_port: u16,
    #[serde(default)]
    pub active_bridge_mode: String,
    #[serde(default)]
    pub error_message: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct NetworkShieldStatus {
    #[serde(default)]
    pub config: NetworkShieldConfig,
    #[serde(default)]
    pub tor: TorStatusDto,
    #[serde(default)]
    pub proxies: Vec<ProxyNodePublic>,
    #[serde(default)]
    pub active_proxy_id: Option<String>,
    #[serde(default)]
    pub active_route_label: String,
    #[serde(default)]
    pub exit_ip: Option<String>,
    #[serde(default)]
    pub exit_country: Option<String>,
    #[serde(default)]
    pub latency_ms: i64,
    #[serde(default)]
    pub kill_switch_blocking: bool,
    #[serde(default)]
    pub healthy_proxy_count: usize,
    #[serde(default)]
    pub total_rotations: u64,
    #[serde(default)]
    pub tor_binary_installed: bool,
    #[serde(default)]
    pub snowflake_installed: bool,
    #[serde(default)]
    pub obfs4_installed: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct RouteProbeResult {
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub exit_ip: Option<String>,
    #[serde(default)]
    pub exit_country: Option<String>,
    #[serde(default)]
    pub latency_ms: i64,
    #[serde(default)]
    pub route_label: String,
    #[serde(default)]
    pub error_message: Option<String>,
}
