use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

use super::default_true;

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
pub struct GatewayProviderCatalogItem {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub default_base_url: String,
    #[serde(default)]
    pub signup_url: String,
    #[serde(default)]
    pub docs_url: String,
    #[serde(default)]
    pub free_limit: i64,
    #[serde(default)]
    pub credits_unit: String,
    #[serde(default)]
    pub cost_note: String,
    #[serde(default)]
    pub supports_zero_credit_sync: bool,
    #[serde(default)]
    pub key_prefix_hint: String,
    #[serde(default)]
    pub capabilities: Vec<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct GatewayCapabilityCoverageEntry {
    #[serde(default)]
    pub covered: bool,
    #[serde(default)]
    pub active_key_count: usize,
    #[serde(default)]
    pub active_providers: Vec<String>,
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
    pub provider: String,
    #[serde(default)]
    pub base_url: String,
    #[serde(default)]
    pub plan: String,
    #[serde(default)]
    pub credits_unit: String,
    #[serde(default)]
    pub monthly_used: i64,
    #[serde(default)]
    pub monthly_limit: i64,
    #[serde(default)]
    pub daily_limit: i64,
    #[serde(default)]
    pub daily_used: i64,
    #[serde(default)]
    pub usage_date: String,
    #[serde(default)]
    pub is_daily_limit_reached: bool,
    #[serde(default)]
    pub supports_zero_credit_sync: bool,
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
    #[serde(default)]
    pub remote_remaining: Option<i64>,
    #[serde(default)]
    pub remote_synced_at: Option<String>,
    #[serde(default)]
    pub priority: i32,
    #[serde(default)]
    pub capabilities: Vec<String>,
    #[serde(default)]
    pub enabled_capabilities: Option<Vec<String>>,
    #[serde(default)]
    pub effective_capabilities: Vec<String>,
    #[serde(default)]
    pub reset_period: String,
    #[serde(default)]
    pub reset_interval_days: u32,
    #[serde(default)]
    pub reset_day_of_month: u32,
    #[serde(default)]
    pub next_reset_at: i64,
    #[serde(default = "default_true")]
    pub auto_reactivate_on_reset: bool,
    #[serde(default)]
    pub auto_archive_on_exhausted: bool,
    #[serde(default = "default_true")]
    pub auto_unarchive_on_reset: bool,
    #[serde(default)]
    pub auto_unarchive_at: i64,
    #[serde(default)]
    pub auto_unarchive_when_pool_exhausted: bool,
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
    pub max_keys: usize,
    #[serde(default)]
    pub active_key_count: usize,
    #[serde(default)]
    pub exhausted_key_count: usize,
    #[serde(default)]
    pub daily_limited_key_count: usize,
    #[serde(default)]
    pub invalid_key_count: usize,
    #[serde(default)]
    pub paused_key_count: usize,
    #[serde(default)]
    pub archived_key_count: usize,
    #[serde(default)]
    pub standby_hot_swap_count: usize,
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
    pub providers_catalog: Vec<GatewayProviderCatalogItem>,
    #[serde(default)]
    pub capability_coverage: BTreeMap<String, GatewayCapabilityCoverageEntry>,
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
    #[serde(default)]
    pub provider: Option<String>,
    #[serde(default)]
    pub zero_credit: bool,
    #[serde(default)]
    pub remote_remaining: Option<i64>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct GatewayQuotaSyncItem {
    #[serde(default)]
    pub key_id: String,
    #[serde(default)]
    pub provider: String,
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub skipped: bool,
    #[serde(default)]
    pub remaining: Option<i64>,
    #[serde(default)]
    pub used: Option<i64>,
    #[serde(default)]
    pub limit: Option<i64>,
    #[serde(default)]
    pub credits_unit: Option<String>,
    #[serde(default, alias = "error")]
    pub message: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct GatewayQuotaSyncResponse {
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub synced: usize,
    #[serde(default)]
    pub results: Vec<GatewayQuotaSyncItem>,
    #[serde(default)]
    pub message: Option<String>,
    #[serde(default)]
    pub gateway: GatewaySnapshot,
}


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
