use serde::{Deserialize, Serialize};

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
    #[serde(default)]
    pub account_joined_date: Option<String>,
    #[serde(default)]
    pub account_country: Option<String>,
    #[serde(default)]
    pub is_verified: bool,
    #[serde(default)]
    pub account_about_checked_at: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct TargetAboutResponse {
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub username: String,
    #[serde(default, alias = "account_joined_date")]
    pub joined_date: Option<String>,
    #[serde(default, alias = "account_country")]
    pub country: Option<String>,
    #[serde(default)]
    pub is_verified: bool,
    #[serde(default)]
    pub requires_session: bool,
    #[serde(default)]
    pub checked_at: i64,
    #[serde(default)]
    pub cached: bool,
    #[serde(default)]
    pub warning: Option<String>,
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
pub struct ActivityCategoryCounts {
    #[serde(default)]
    pub posts: u32,
    #[serde(default)]
    pub stories: u32,
    #[serde(default)]
    pub reposts: u32,
    #[serde(default)]
    pub comments: u32,
    #[serde(default)]
    pub changes: u32,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct TimeOfDayBreakdown {
    #[serde(default)]
    pub morning: u32,
    #[serde(default)]
    pub afternoon: u32,
    #[serde(default)]
    pub evening: u32,
    #[serde(default)]
    pub night: u32,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ActivityDayCell {
    #[serde(default)]
    pub date: String,
    #[serde(default)]
    pub total: u32,
    #[serde(default)]
    pub level: u8,
    #[serde(default)]
    pub posts: u32,
    #[serde(default)]
    pub stories: u32,
    #[serde(default)]
    pub reposts: u32,
    #[serde(default)]
    pub comments: u32,
    #[serde(default)]
    pub changes: u32,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ActivityHeatmapSummary {
    #[serde(default)]
    pub total_events: u32,
    #[serde(default)]
    pub active_days: u32,
    #[serde(default)]
    pub peak_day: usize,
    #[serde(default)]
    pub peak_hour: usize,
    #[serde(default)]
    pub peak_count: u32,
    #[serde(default)]
    pub night_activity_pct: f64,
    #[serde(default)]
    pub current_streak_days: u32,
    #[serde(default)]
    pub longest_streak_days: u32,
    #[serde(default)]
    pub by_category: ActivityCategoryCounts,
    #[serde(default)]
    pub hourly_totals: Vec<u32>,
    #[serde(default)]
    pub weekday_totals: Vec<u32>,
    #[serde(default)]
    pub time_of_day: TimeOfDayBreakdown,
    #[serde(default)]
    pub chronotype: String,
    #[serde(default)]
    pub weekday_events: u32,
    #[serde(default)]
    pub weekend_events: u32,
    #[serde(default)]
    pub weekend_activity_pct: f64,
    #[serde(default)]
    pub consistency_score: u8,
    #[serde(default)]
    pub avg_per_active_day: f64,
    #[serde(default)]
    pub trend_delta_pct: Option<i32>,
    #[serde(default)]
    pub quietest_hour_start: Option<usize>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ActivityHeatmapData {
    #[serde(default)]
    pub target_id: String,
    #[serde(default)]
    pub range: String,
    #[serde(default)]
    pub category: String,
    #[serde(default)]
    pub tz_offset_minutes: i32,
    #[serde(default)]
    pub matrix_7x24: Vec<Vec<u32>>,
    #[serde(default)]
    pub max_cell: u32,
    #[serde(default)]
    pub daily_calendar: Vec<ActivityDayCell>,
    #[serde(default)]
    pub summary: ActivityHeatmapSummary,
}

