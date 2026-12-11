import type { Language } from './locales/meta';

export type ThemeMode = 'system' | 'light' | 'dark';

export interface Target {
  id: string;
  username: string;
  full_name: string;
  biography: string;
  is_private: boolean;
  followed_by_viewer: boolean;
  media_count: number;
  followers_count: number;
  following_count: number;
  latest_story_at: number;
  profile_pic_path: string | null;
  status: string;
  turbo_mode: boolean;
  check_interval_seconds: number;
  session_policy?: 'auto' | 'use_session' | 'no_session';
  api_gateway_policy?: 'global' | 'fallback' | 'priority' | 'off';
  last_checked_at: string | null;
  last_status_change_at: string | null;
  created_at: string;
  account_joined_date?: string | null;
  account_country?: string | null;
  is_verified?: boolean;
  account_about_checked_at?: number;
}

export interface TargetAboutResponse {
  target_id: string;
  username: string;
  joined_date: string | null;
  country: string | null;
  is_verified: boolean;
  requires_session: boolean;
  checked_at: number;
  cached?: boolean;
}

export interface ChangeLog {
  id: number;
  target_id: string;
  event_type: string;
  old_value: string;
  new_value: string;
  timestamp: string;
}

export interface ArchivedMedia {
  id: string;
  target_id: string;
  media_type: 'post' | 'reel' | 'story' | 'highlight';
  highlight_title: string | null;
  caption: string | null;
  cdn_url: string;
  relative_file_path: string;
  file_size_bytes: number;
  posted_at: string;
  download_status: 'pending' | 'downloading' | 'completed' | 'failed';
  downloaded_at: string | null;
  is_vanished: boolean;
  vanished_at: string | null;
}

export type PoolMode = 'OFF' | 'FIXED_COUNT' | 'PERCENTAGE' | 'AUTO_ADAPTIVE';
export type TargetPoolOverrideMode = 'GLOBAL' | PoolMode;
export type ArchiverSpeedPreset = 'ECO' | 'BALANCED' | 'FAST' | 'TURBO';
export type YtDlpQuality = 'BEST' | 'HD_1080' | 'HD_720' | 'DATA_SAVER';

export interface SystemSettings {
  enable_termux_api: boolean;
  telegram_bot_token: string;
  telegram_chat_id: string;
  notification_language: Language;
  has_session_cookie: boolean;
  pool_mode: PoolMode;
  pool_fixed_threshold: number;
  pool_percent_threshold: number;
  pool_digest_minutes: number;
  pool_cooldown_minutes: number;
  pool_anti_flicker: boolean;
  pool_spike_alert: boolean;
  pool_apply_following: boolean;
  pool_suppress_logs: boolean;
  list_completeness_guard: boolean;
  archiver_speed_preset: ArchiverSpeedPreset;
  download_workers: number;
  max_posts_sync_limit: number;
  yt_dlp_enabled: boolean;
  yt_dlp_quality: YtDlpQuality;
  auto_download_media: boolean;
  yt_dlp_available: boolean;
  reposts_enabled?: boolean;
  reposts_reuse_archives?: boolean;
  reposts_cache_on_open?: boolean;
  reposts_cache_max_mb?: number;
  reposts_cache_retention_days?: number;
  reposts_notify_new?: boolean;
  reposts_notify_vanished?: boolean;
  log_max_entries?: number;
  log_min_level?: 'D' | 'I' | 'W' | 'E' | string;
  comment_archive_concurrency?: number;
  comment_archive_max_per_post?: number;
}

export interface DownloadItem {
  id: string;
  target_id: string;
  username: string;
  shortcode: string;
  media_type: 'post' | 'reel' | 'story' | 'highlight' | string;
  cdn_url: string;
  relative_file_path: string;
  caption: string;
  status: 'queued' | 'downloading' | 'paused' | 'completed' | 'failed' | 'cancelled';
  progress: number;
  file_size_bytes: number;
  speed_bps: number;
  provider: string | null;
  error: string | null;
  updated_at: string;
}

export interface DownloadSummary {
  active: number;
  queued: number;
  paused: number;
  completed: number;
  failed: number;
  total_speed_bps: number;
  paused_all: boolean;
  workers: number;
}

export interface DownloadsResponse {
  items: DownloadItem[];
  summary: DownloadSummary;
  archiving_targets: string[];
}

export interface TargetPoolConfig {
  override_mode: TargetPoolOverrideMode;
  custom_threshold: number;
  custom_percent: number;
  custom_digest_minutes: number;
  custom_cooldown_minutes: number;
  last_flushed_at?: string | null;
}

export interface DevLogEntry {
  id: number;
  timestamp: string;
  level: 'D' | 'I' | 'W' | 'E' | string;
  tag: string;
  message: string;
}

export interface DevLogsConfig {
  max_entries: number;
  min_level: 'D' | 'I' | 'W' | 'E' | string;
}

export interface DevLogsResponse {
  logs: DevLogEntry[];
  total: number;
  tags: string[];
  config: DevLogsConfig;
}

export interface RelationshipUser {
  id: string;
  username: string;
  full_name: string;
  profile_pic_url: string;
  is_private: boolean;
}

export interface FollowerAudit {
  id: number;
  target_id: string;
  event_type: 'follower_gained' | 'follower_lost' | 'following_gained' | 'following_lost' | string;
  username: string;
  full_name: string;
  profile_pic_url: string;
  timestamp: string;
}

export interface RelationshipsResponse {
  followers: RelationshipUser[];
  following: RelationshipUser[];
  audits: FollowerAudit[];
}

export interface FollowerHistoryPoint {
  id: number;
  target_id: string;
  followers_count: number;
  following_count: number;
  media_count: number;
  recorded_at: string;
}

export interface MediaAsset {
  id: string;
  media_id: string;
  target_id: string;
  position: number;
  media_type: 'image' | 'video' | string;
  cdn_url: string;
  relative_file_path: string;
  file_size_bytes: number;
}

export interface PostComment {
  id: string;
  post_id: string;
  target_id: string;
  parent_comment_id: string | null;
  author_username: string;
  author_full_name: string;
  is_verified: boolean;
  text: string;
  like_count: number;
  reply_count: number;
  created_at: string;
  collection_status: string;
  media_key?: string | null;
  media_type?: string | null;
  media_url?: string | null;
  media_preview_url?: string | null;
  media_width?: number;
  media_height?: number;
  media_title?: string | null;
  is_deleted?: boolean;
  deleted_at?: string | null;
  first_seen_at?: string | null;
  last_seen_at?: string | null;
}

export interface PostCommentsSyncResponse {
  comments: PostComment[];
  count: number;
  fetched: number;
  deleted_detected: number;
  source?: string | null;
  diagnostics?: string[];
  error_message?: string | null;
}

export interface CommentTracker {
  id: number;
  target_id: string | null;
  tracked_username: string;
  note: string;
  enabled: boolean;
  created_at: string;
}

export interface CommentArchiveJobStatus {
  target_id: string;
  running: boolean;
  cancelled: boolean;
  total_posts: number;
  processed_posts: number;
  succeeded_posts: number;
  failed_posts: number;
  total_comments_collected: number;
  current_shortcode: string | null;
  last_error: string | null;
  updated_at: string;
}

export interface BatchCommentArchiveRequest {
  limit_per_post?: number;
  max_posts?: number;
  shortcodes?: string[];
  concurrency?: number;
}

export interface ProviderHealth {
  provider_id: string;
  status: 'healthy' | 'degraded' | 'cooldown' | string;
  consecutive_failures: number;
  cooldown_until: number;
  success_count: number;
  failure_count: number;
  last_error: string | null;
  updated_at: string;
}

export interface NotificationRecord {
  id: number;
  target_id: string;
  username: string;
  event_type: string;
  title: string;
  body: string;
  is_read: boolean;
  timestamp: string;
  media_thumbnail?: string | null;
  media_type?: string | null;
  ref_id?: string | null;
}

export interface NotificationRule {
  scope_key: string;
  enabled: boolean;
  privacy_change: boolean;
  bio_change: boolean;
  avatar_change: boolean;
  post_count_change: boolean;
  post_vanished: boolean;
  story_added: boolean;
  followers_change: boolean;
  following_change: boolean;
  quiet_start: string | null;
  quiet_end: string | null;
}

export interface TargetStorageBreakdown {
  target_id: string;
  username: string;
  total_bytes: number;
  posts_bytes: number;
  reels_bytes: number;
  stories_bytes: number;
  highlights_bytes: number;
  avatars_bytes: number;
  file_count: number;
  comments_count?: number;
  reposts_count?: number;
  relationships_count?: number;
}

export interface StorageOverview {
  total_bytes: number;
  db_bytes: number;
  logs_bytes: number;
  archives_bytes: number;
  comment_cache_bytes?: number;
  orphan_bytes: number;
  orphan_dirs: number;
  vault_isolated?: boolean;
  vault_nomedia?: boolean;
  targets: TargetStorageBreakdown[];
}

export type StorageCleanupScope =
  | 'logs'
  | 'target_media'
  | 'target_posts'
  | 'target_reels'
  | 'target_stories'
  | 'target_highlights'
  | 'target_avatars'
  | 'target_comments'
  | 'target_reposts'
  | 'target_followers'
  | 'comment_media_cache'
  | 'orphans';

export interface AuthStatus {
  enabled: boolean;
  locked: boolean;
  timeout_minutes: number;
  vault_isolated?: boolean;
}

export interface UpdateCheckResult {
  current_version: string;
  current_version_code: number;
  latest_tag: string;
  latest_version: string;
  latest_version_code: number;
  update_available: boolean;
  channel: string;
  published_at: string;
  apk_name: string;
  apk_url: string;
  apk_size_bytes: number;
  sha256: string | null;
  release_url: string;
  changelog_az: string;
  changelog_en: string;
  changelog_ru: string;
  source: string;
  checked_at: string;
}

export interface BackupImportOptions {
  import_targets: boolean;
  import_settings: boolean;
  import_notification_rules: boolean;
  conflict_mode: 'merge' | 'skip';
  include_secrets: boolean;
}

export interface BackupImportSummary {
  targets_added: number;
  targets_updated: number;
  targets_skipped: number;
  pool_overrides_applied: number;
  settings_applied: number;
  rules_applied: number;
  warnings: string[];
}

export interface BackupImportResponse {
  status: string;
  summary: BackupImportSummary;
  appearance?: {
    theme_mode?: ThemeMode;
    language?: Language;
  } | null;
}

export type RepostQuickSource = 'own_archive' | 'cross_archive' | 'repost_cache' | 'online_only';

export interface RepostRecord {
  id: string;
  target_id: string;
  original_shortcode: string;
  original_media_id?: string | null;
  original_author_username: string;
  original_author_full_name?: string | null;
  original_author_avatar_url?: string | null;
  media_type: 'photo' | 'video' | 'carousel' | string;
  caption?: string | null;
  thumbnail_url?: string | null;
  reposted_at?: number | string | null;
  first_seen_at: number | string;
  last_seen_at: number | string;
  is_vanished: boolean;
  vanished_at?: number | string | null;
  cache_relative_path?: string | null;
  cache_size_bytes: number;
  last_accessed_at?: number | string | null;
  quick_source?: RepostQuickSource;
  archive_owner_username?: string | null;
}

export type RepostOpenSource =
  | 'own_archive'
  | 'cross_archive'
  | 'repost_cache'
  | 'online_cached_now'
  | 'online_stream'
  | 'removed_before_open'
  | 'error';

export interface RepostOpenResult {
  status: string;
  source: RepostOpenSource;
  owner_username?: string | null;
  media_url?: string | null;
  media_type?: string | null;
  cached_now?: boolean;
  error?: string | null;
}

export interface RepostCacheStats {
  total_bytes: number;
  max_bytes: number;
  max_mb: number;
  item_count: number;
  retention_days: number;
}

export type ActivityHeatmapRange = '30d' | '90d' | '1y' | 'all';
export type ActivityHeatmapCategory = 'all' | 'posts' | 'stories' | 'reposts' | 'comments' | 'changes';

export interface ActivityCategoryCounts {
  posts: number;
  stories: number;
  reposts: number;
  comments?: number;
  changes: number;
}

export interface ActivityTimeOfDayBreakdown {
  morning: number;
  afternoon: number;
  evening: number;
  night: number;
}

export interface ActivityDayCell {
  date: string;
  total: number;
  level: number;
  posts: number;
  stories: number;
  reposts: number;
  comments?: number;
  changes: number;
}

export interface ActivityHeatmapSummary {
  total_events: number;
  active_days: number;
  peak_day: number;
  peak_hour: number;
  peak_count: number;
  night_activity_pct: number;
  current_streak_days: number;
  longest_streak_days: number;
  by_category: ActivityCategoryCounts;
  hourly_totals?: number[];
  weekday_totals?: number[];
  time_of_day?: ActivityTimeOfDayBreakdown;
  chronotype?: 'early_bird' | 'daytime' | 'evening' | 'night_owl' | 'balanced' | string;
  weekday_events?: number;
  weekend_events?: number;
  weekend_activity_pct?: number;
  consistency_score?: number;
  avg_per_active_day?: number;
  trend_delta_pct?: number | null;
  quietest_hour_start?: number | null;
}

export interface ActivityHeatmapResponse {
  target_id: string;
  range: string;
  category: string;
  tz_offset_minutes: number;
  matrix_7x24: number[][];
  max_cell: number;
  daily_calendar: ActivityDayCell[];
  summary: ActivityHeatmapSummary;
}

export type RelayGatewayMode = 'off' | 'fallback' | 'priority';
export type RelayGatewayPlan = 'free' | 'pro' | 'ultra' | 'mega' | 'custom';
export type RelayGatewayKeyStatus =
  | 'active'
  | 'quota_exceeded'
  | 'invalid_key'
  | 'paused'
  | 'archived';
export type RelayGatewayResetPeriod =
  | 'monthly'
  | 'every_n_days'
  | 'weekly'
  | 'daily'
  | 'manual';
export type RelayGatewayProviderId = 'apish' | 'extracto' | 'hasdata' | 'apify' | 'scraperapi' | 'custom';

export interface RelayGatewayProviderCatalogItem {
  id: RelayGatewayProviderId | string;
  name?: string;
  display_name?: string;
  default_base_url: string;
  signup_url?: string;
  docs_url?: string;
  free_limit?: number;
  default_free_limit?: number;
  credits_unit: string;
  cost_note?: string;
  supports_zero_credit_sync: boolean;
  key_prefix_hint?: string;
  capabilities: string[];
}

export interface RelayGatewayCapabilityCoverageItem {
  covered: boolean;
  active_key_count: number;
  active_providers: string[];
}

export interface RelayGatewayKeySlot {
  id: string;
  label: string;
  key_masked: string;
  provider?: RelayGatewayProviderId | string;
  base_url?: string;
  plan: RelayGatewayPlan;
  credits_unit?: string;
  monthly_used: number;
  monthly_limit: number;
  daily_limit?: number;
  daily_used?: number;
  usage_date?: string;
  is_daily_limit_reached?: boolean;
  supports_zero_credit_sync?: boolean;
  status: RelayGatewayKeyStatus;
  cooldown_until: number;
  last_status: string;
  last_error: string | null;
  last_latency_ms: number;
  remote_remaining?: number | null;
  remote_synced_at?: string | null;
  priority?: number;
  capabilities?: string[];
  enabled_capabilities?: string[] | null;
  effective_capabilities?: string[];
  reset_period?: RelayGatewayResetPeriod;
  reset_interval_days?: number;
  reset_day_of_month?: number;
  next_reset_at?: number;
  auto_reactivate_on_reset?: boolean;
  auto_archive_on_exhausted?: boolean;
  auto_unarchive_on_reset?: boolean;
  auto_unarchive_at?: number;
  auto_unarchive_when_pool_exhausted?: boolean;
}

export interface RelayGatewayFeatures {
  stories: boolean;
  comments: boolean;
  profiles: boolean;
  posts?: boolean;
  audience: boolean;
}

export interface RelayGatewayConfig {
  has_key: boolean;
  key_masked: string;
  keys?: RelayGatewayKeySlot[];
  max_keys?: number;
  active_key_count?: number;
  daily_limited_key_count?: number;
  exhausted_key_count?: number;
  invalid_key_count?: number;
  paused_key_count?: number;
  archived_key_count?: number;
  standby_hot_swap_count?: number;
  mode: RelayGatewayMode;
  plan: RelayGatewayPlan;
  base_url: string;
  monthly_used: number;
  monthly_limit: number;
  usage_month: string;
  is_operational: boolean;
  features: RelayGatewayFeatures;
  providers_catalog?: RelayGatewayProviderCatalogItem[];
  capability_coverage?: Record<string, RelayGatewayCapabilityCoverageItem>;
  last_status: string;
  last_error: string | null;
  last_latency_ms: number;
  last_checked_at: string | null;
}

export interface RelayGatewayTestResult {
  ok: boolean;
  status: string;
  http_code: number;
  latency_ms: number;
  message: string;
  sample_username?: string | null;
  provider?: string | null;
  zero_credit?: boolean;
  remote_remaining?: number | null;
}

export interface RelayGatewayQuotaSyncItem {
  key_id: string;
  provider: string;
  ok: boolean;
  skipped?: boolean;
  remaining?: number | null;
  used?: number | null;
  limit?: number | null;
  credits_unit?: string;
  latency_ms?: number;
  message?: string | null;
  error?: string | null;
}

export interface RelayGatewayQuotaSyncResponse {
  status: string;
  synced: number;
  results: RelayGatewayQuotaSyncItem[];
  gateway: RelayGatewayConfig;
}

export interface RelayGatewayUpdatePayload {
  api_key?: string;
  clear_api_key?: boolean;
  add_key?: {
    label?: string;
    api_key: string;
    plan?: RelayGatewayPlan;
    provider?: RelayGatewayProviderId | string;
    base_url?: string;
    monthly_limit?: number;
    daily_limit?: number;
    priority?: number;
    initial_status?: 'active' | 'archived';
    enabled_capabilities?: string[];
    reset_period?: RelayGatewayResetPeriod;
    reset_interval_days?: number;
    reset_day_of_month?: number;
    auto_reactivate_on_reset?: boolean;
    auto_archive_on_exhausted?: boolean;
    auto_unarchive_on_reset?: boolean;
    auto_unarchive_at?: number;
    auto_unarchive_when_pool_exhausted?: boolean;
  };
  remove_key_id?: string;
  toggle_pause_key_id?: string;
  archive_key_id?: string;
  unarchive_key_id?: string;
  reset_key_id?: string;
  update_key_plan?: {
    id: string;
    plan?: RelayGatewayPlan;
    monthly_limit?: number;
    daily_limit?: number;
    label?: string;
    priority?: number;
    provider?: RelayGatewayProviderId | string;
    base_url?: string;
    enabled_capabilities?: string[];
    clear_capability_filter?: boolean;
    reset_period?: RelayGatewayResetPeriod;
    reset_interval_days?: number;
    reset_day_of_month?: number;
    next_reset_at?: number;
    auto_reactivate_on_reset?: boolean;
    auto_archive_on_exhausted?: boolean;
    auto_unarchive_on_reset?: boolean;
    auto_unarchive_at?: number;
    auto_unarchive_when_pool_exhausted?: boolean;
  };
  update_key_priority?: {
    id: string;
    priority: number;
  };
  mode?: RelayGatewayMode;
  plan?: RelayGatewayPlan;
  base_url?: string;
  features?: Partial<RelayGatewayFeatures>;
  reset_usage?: boolean;
}

export type NetworkShieldMode = 'direct' | 'tor' | 'proxy' | 'smart';
export type TorEngineSource = 'embedded' | 'external';
export type TorBridgeMode = 'none' | 'snowflake' | 'obfs4';

export interface NetworkRoutingScope {
  instagram_api: boolean;
  webview: boolean;
  media_downloads: boolean;
  gateway_and_updates: boolean;
}

export interface NetworkShieldConfig {
  mode: NetworkShieldMode;
  kill_switch_enabled: boolean;
  auto_rotate_on_rate_limit: boolean;
  sticky_session_protection: boolean;
  tor_engine_source: TorEngineSource;
  external_tor_host: string;
  external_tor_port: number;
  tor_bridge_mode: TorBridgeMode;
  custom_bridge_lines: string[];
  routing_scope: NetworkRoutingScope;
  mask_exit_ip: boolean;
}

export interface NetworkProxyNode {
  id: string;
  label: string;
  protocol: string;
  host: string;
  port: number;
  has_auth: boolean;
  safe_uri: string;
  enabled: boolean;
  status: string;
  latency_ms: number;
  exit_ip: string | null;
  exit_country: string | null;
  consecutive_failures: number;
  cooldown_until: number;
  last_tested_at: number;
}

export interface NetworkTorStatus {
  state: 'stopped' | 'starting' | 'bootstrapping' | 'ready' | 'error' | string;
  bootstrap_percent: number;
  summary: string;
  socks_host: string;
  socks_port: number;
  control_port: number;
  active_bridge_mode: string;
  error_message: string | null;
}

export interface NetworkShieldStatus {
  config: NetworkShieldConfig;
  tor: NetworkTorStatus;
  proxies: NetworkProxyNode[];
  active_proxy_id: string | null;
  active_route_label: string;
  exit_ip: string | null;
  exit_country: string | null;
  latency_ms: number;
  kill_switch_blocking: boolean;
  healthy_proxy_count: number;
  total_rotations: number;
  tor_binary_installed: boolean;
  snowflake_installed: boolean;
  obfs4_installed: boolean;
}

export interface NetworkRouteProbe {
  ok: boolean;
  exit_ip: string | null;
  exit_country: string | null;
  latency_ms: number;
  route_label: string;
  error_message: string | null;
}



