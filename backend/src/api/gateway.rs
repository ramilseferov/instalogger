use axum::{
    extract::State,
    http::StatusCode,
    response::IntoResponse,
    Json,
};
use chrono::Utc;
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::collections::BTreeSet;
use std::net::IpAddr;
use std::sync::Arc;

use crate::api::AppState;
use crate::db::Database;

pub const DEFAULT_BASE_URL: &str = "https://scraperapi.to/scrape/instagram-scraper";
pub const MAX_KEYS: usize = 20;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StoredGatewayKey {
    pub id: String,
    pub label: String,
    pub api_key: String,
    #[serde(default = "default_provider")]
    pub provider: String, // apish | extracto | hasdata | apify | scraperapi | custom
    #[serde(default)]
    pub base_url: Option<String>,
    #[serde(default = "default_plan")]
    pub plan: String,
    #[serde(default = "default_credits_unit")]
    pub credits_unit: String, // calls | credits | usd_cents
    #[serde(default = "default_monthly_limit")]
    pub monthly_limit: i64,
    #[serde(default)]
    pub monthly_used: i64,
    #[serde(default)]
    pub usage_month: String,
    #[serde(default)]
    pub daily_limit: i64, // 0 = unlimited per-key daily cap
    #[serde(default)]
    pub daily_used: i64,
    #[serde(default)]
    pub usage_date: String,
    #[serde(default = "default_status")]
    pub status: String, // active | quota_exceeded | invalid_key | paused
    #[serde(default)]
    pub cooldown_until: i64,
    #[serde(default = "default_last_status")]
    pub last_status: String,
    #[serde(default)]
    pub last_error: String,
    #[serde(default)]
    pub last_latency_ms: i64,
    #[serde(default)]
    pub remote_remaining: Option<i64>,
    #[serde(default)]
    pub remote_synced_at: Option<String>,
    #[serde(default)]
    pub priority: i32, // 0 = automatic provider rank, 1..100 = user priority
}

fn default_provider() -> String {
    "scraperapi".to_string()
}

fn default_credits_unit() -> String {
    "calls".to_string()
}

fn default_plan() -> String {
    "free".to_string()
}

fn default_monthly_limit() -> i64 {
    1_000
}

fn default_status() -> String {
    "active".to_string()
}

fn default_last_status() -> String {
    "idle".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GatewayFeaturesPayload {
    pub stories: Option<bool>,
    pub comments: Option<bool>,
    pub profiles: Option<bool>,
    pub posts: Option<bool>,
    pub audience: Option<bool>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AddKeyPayload {
    pub label: Option<String>,
    pub api_key: String,
    pub plan: Option<String>,
    pub provider: Option<String>,
    pub base_url: Option<String>,
    pub monthly_limit: Option<i64>,
    pub daily_limit: Option<i64>,
    pub priority: Option<i32>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpdateKeyPlanPayload {
    pub id: String,
    #[serde(default)]
    pub plan: Option<String>,
    #[serde(default)]
    pub monthly_limit: Option<i64>,
    #[serde(default)]
    pub daily_limit: Option<i64>,
    #[serde(default)]
    pub label: Option<String>,
    #[serde(default)]
    pub priority: Option<i32>,
    #[serde(default)]
    pub provider: Option<String>,
    #[serde(default)]
    pub base_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpdateKeyPriorityPayload {
    pub id: String,
    pub priority: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpdateGatewayPayload {
    pub api_key: Option<String>,
    pub clear_api_key: Option<bool>,
    pub add_key: Option<AddKeyPayload>,
    pub remove_key_id: Option<String>,
    pub toggle_pause_key_id: Option<String>,
    pub reset_key_id: Option<String>,
    pub update_key_plan: Option<UpdateKeyPlanPayload>,
    pub update_key_priority: Option<UpdateKeyPriorityPayload>,
    pub mode: Option<String>,
    pub plan: Option<String>,
    pub base_url: Option<String>,
    pub features: Option<GatewayFeaturesPayload>,
    pub reset_usage: Option<bool>,
}

#[derive(Debug, Clone, Deserialize, Default)]
pub struct TestGatewayPayload {
    pub probe_username: Option<String>,
    pub key_id: Option<String>,
    pub live_probe: Option<bool>,
}

#[derive(Debug, Clone, Deserialize, Default)]
pub struct SyncQuotasPayload {
    pub key_id: Option<String>,
}

pub fn normalize_provider(raw: &str) -> &'static str {
    match raw.trim().to_ascii_lowercase().as_str() {
        "apish" | "api.sh" | "api_sh" => "apish",
        "extracto" | "extracto.cloud" => "extracto",
        "hasdata" | "hasdata.com" => "hasdata",
        "apify" | "apify.com" => "apify",
        "custom" => "custom",
        _ => "scraperapi",
    }
}

pub fn detect_provider_from_key(raw_key: &str) -> Option<&'static str> {
    let trimmed = raw_key.trim();
    if trimmed.starts_with("ash_live_") || trimmed.starts_with("ash_") {
        Some("apish")
    } else if trimmed.starts_with("ext_") {
        Some("extracto")
    } else if trimmed.starts_with("apify_api_") {
        Some("apify")
    } else {
        None
    }
}

pub fn provider_default_base_url(provider: &str) -> &'static str {
    match normalize_provider(provider) {
        "apish" => "https://api.api.sh",
        "extracto" => "https://extracto.cloud/api/v1",
        "hasdata" => "https://api.hasdata.com",
        "apify" => "https://api.apify.com/v2",
        _ => DEFAULT_BASE_URL,
    }
}

pub fn provider_credits_unit(provider: &str) -> &'static str {
    match normalize_provider(provider) {
        "apish" | "extracto" | "hasdata" => "credits",
        "apify" => "usd_cents",
        _ => "calls",
    }
}

pub fn provider_default_limit(provider: &str, plan: &str) -> i64 {
    let norm_plan = normalize_plan(plan);
    match normalize_provider(provider) {
        "apish" => {
            if norm_plan == "free" {
                1_000
            } else {
                plan_monthly_limit(norm_plan)
            }
        }
        "extracto" => {
            if norm_plan == "free" {
                2_500
            } else {
                plan_monthly_limit(norm_plan)
            }
        }
        "hasdata" => {
            if norm_plan == "free" {
                1_000
            } else {
                plan_monthly_limit(norm_plan)
            }
        }
        "apify" => {
            if norm_plan == "free" {
                500
            } else {
                plan_monthly_limit(norm_plan)
            }
        }
        _ => plan_monthly_limit(norm_plan),
    }
}

pub fn provider_capabilities(provider: &str) -> &'static [&'static str] {
    match normalize_provider(provider) {
        "apish" => &["profiles", "posts", "reels", "highlights", "comments"],
        "extracto" => &["stories", "profiles", "posts", "comments"],
        "hasdata" => &["comments", "profiles", "posts", "reels"],
        "apify" => &["profiles", "posts", "reels", "tagged_posts", "comments"],
        _ => &[
            "profiles",
            "posts",
            "reels",
            "stories",
            "highlights",
            "comments",
            "tagged_posts",
            "audience",
        ],
    }
}

pub fn provider_supports_zero_credit_sync(provider: &str) -> bool {
    matches!(normalize_provider(provider), "apish" | "extracto" | "apify")
}

pub fn providers_catalog_json() -> serde_json::Value {
    json!([
        {
            "id": "apish",
            "name": "API.SH",
            "display_name": "API.SH",
            "default_base_url": "https://api.api.sh",
            "signup_url": "https://app.api.sh/signup",
            "docs_url": "https://api.sh/docs",
            "free_limit": 1_000,
            "default_free_limit": 1_000,
            "credits_unit": "credits",
            "cost_note": "1 cr / call",
            "supports_zero_credit_sync": true,
            "key_prefix_hint": "ash_live_",
            "capabilities": provider_capabilities("apish"),
        },
        {
            "id": "extracto",
            "name": "Extracto",
            "display_name": "Extracto",
            "default_base_url": "https://extracto.cloud/api/v1",
            "signup_url": "https://extracto.cloud/api",
            "docs_url": "https://extracto.cloud/docs",
            "free_limit": 2_500,
            "default_free_limit": 2_500,
            "credits_unit": "credits",
            "cost_note": "Dynamic · Active 24h Stories + GIFs",
            "supports_zero_credit_sync": true,
            "key_prefix_hint": "ext_",
            "capabilities": provider_capabilities("extracto"),
        },
        {
            "id": "hasdata",
            "name": "HasData",
            "display_name": "HasData",
            "default_base_url": "https://api.hasdata.com",
            "signup_url": "https://app.hasdata.com/sign-up",
            "docs_url": "https://docs.hasdata.com/apis/instagram/comments",
            "free_limit": 1_000,
            "default_free_limit": 1_000,
            "credits_unit": "credits",
            "cost_note": "10 cr / call · Carousels + GIFs",
            "supports_zero_credit_sync": false,
            "key_prefix_hint": "",
            "capabilities": provider_capabilities("hasdata"),
        },
        {
            "id": "apify",
            "name": "Apify",
            "display_name": "Apify",
            "default_base_url": "https://api.apify.com/v2",
            "signup_url": "https://console.apify.com/sign-up",
            "docs_url": "https://docs.apify.com/api",
            "free_limit": 500,
            "default_free_limit": 500,
            "credits_unit": "usd_cents",
            "cost_note": "$5/mo · Mentions + Stats",
            "supports_zero_credit_sync": true,
            "key_prefix_hint": "apify_api_",
            "capabilities": provider_capabilities("apify"),
        },
        {
            "id": "scraperapi",
            "name": "ScraperAPI",
            "display_name": "ScraperAPI",
            "default_base_url": DEFAULT_BASE_URL,
            "signup_url": "https://scraperapi.to",
            "docs_url": "https://scraperapi.to",
            "free_limit": 1_000,
            "default_free_limit": 1_000,
            "credits_unit": "calls",
            "cost_note": "Legacy POST JSON · Full Suite",
            "supports_zero_credit_sync": false,
            "key_prefix_hint": "",
            "capabilities": provider_capabilities("scraperapi"),
        }
    ])
}

pub fn plan_monthly_limit(plan: &str) -> i64 {
    match plan.trim().to_lowercase().as_str() {
        "pro" => 50_000,
        "ultra" => 250_000,
        "mega" => 1_000_000,
        _ => 1_000,
    }
}

pub fn normalize_plan(plan: &str) -> &'static str {
    match plan.trim().to_lowercase().as_str() {
        "pro" => "pro",
        "ultra" => "ultra",
        "mega" => "mega",
        "custom" => "custom",
        _ => "free",
    }
}

pub fn normalize_mode(mode: &str) -> &'static str {
    match mode.trim().to_lowercase().as_str() {
        "off" => "off",
        "priority" => "priority",
        _ => "fallback",
    }
}

pub fn mask_api_key(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let chars: Vec<char> = trimmed.chars().collect();
    if chars.len() <= 4 {
        return "••••".to_string();
    }
    let tail: String = chars[chars.len() - 4..].iter().collect();
    format!("••••{}", tail)
}

/// Validates a custom HTTPS Cloud API Gateway endpoint URL strictly against SSRF.
pub fn validate_base_url(raw: &str) -> Result<String, &'static str> {
    let candidate = raw.trim().trim_end_matches('/');
    if candidate.is_empty() {
        return Err("Endpoint URL cannot be empty");
    }
    let rest = candidate
        .strip_prefix("https://")
        .ok_or("Endpoint URL must use HTTPS")?;
    let authority = rest.split('/').next().unwrap_or("");
    if authority.is_empty() || authority.contains('@') {
        return Err("Invalid endpoint authority or embedded credentials");
    }
    let host = if authority.starts_with('[') {
        authority
            .trim_start_matches('[')
            .split(']')
            .next()
            .unwrap_or("")
    } else {
        authority.split(':').next().unwrap_or("")
    }
    .trim()
    .to_lowercase();

    if host.is_empty() || !host.contains('.') {
        return Err("Invalid public host");
    }
    if host == "localhost"
        || host.ends_with(".localhost")
        || host.ends_with(".local")
        || host.ends_with(".internal")
    {
        return Err("Private or local network endpoints are not permitted");
    }
    if let Ok(ip) = host.parse::<IpAddr>() {
        let blocked = match ip {
            IpAddr::V4(v4) => {
                let o = v4.octets();
                v4.is_private()
                    || v4.is_loopback()
                    || v4.is_link_local()
                    || v4.is_broadcast()
                    || v4.is_multicast()
                    || v4.is_unspecified()
                    || (o[0] == 100 && (64..=127).contains(&o[1]))
            }
            IpAddr::V6(v6) => {
                v6.is_loopback()
                    || v6.is_unspecified()
                    || v6.is_multicast()
                    || ((v6.segments()[0] & 0xfe00) == 0xfc00)
                    || ((v6.segments()[0] & 0xffc0) == 0xfe80)
            }
        };
        if blocked {
            return Err("Private or reserved IP endpoints are not permitted");
        }
    }
    Ok(candidate.to_string())
}

fn load_key_pool(
    db: &Database,
    month_now: &str,
    today_now: &str,
    default_plan: &str,
) -> Vec<StoredGatewayKey> {
    let raw_pool = db
        .get_setting("relay_api_keys_json")
        .unwrap_or(None)
        .unwrap_or_default();

    let mut keys: Vec<StoredGatewayKey> = if !raw_pool.trim().is_empty() {
        serde_json::from_str::<Vec<StoredGatewayKey>>(&raw_pool).unwrap_or_default()
    } else {
        Vec::new()
    };

    if keys.is_empty() {
        let legacy = db
            .get_setting("relay_api_key")
            .unwrap_or(None)
            .unwrap_or_default();
        if !legacy.trim().is_empty() {
            let stored_month = db
                .get_setting("relay_api_usage_month")
                .unwrap_or(None)
                .unwrap_or_default();
            let used = if stored_month == month_now {
                db.get_setting("relay_api_monthly_used")
                    .unwrap_or(None)
                    .and_then(|s| s.parse::<i64>().ok())
                    .unwrap_or(0)
                    .max(0)
            } else {
                0
            };
            let plan = normalize_plan(default_plan);
            let provider = detect_provider_from_key(legacy.trim()).unwrap_or("scraperapi");
            let limit = provider_default_limit(provider, plan);
            keys.push(StoredGatewayKey {
                id: "key_primary".to_string(),
                label: "Primary Key".to_string(),
                api_key: legacy.trim().to_string(),
                provider: provider.to_string(),
                base_url: None,
                plan: plan.to_string(),
                credits_unit: provider_credits_unit(provider).to_string(),
                monthly_limit: limit,
                monthly_used: used,
                usage_month: month_now.to_string(),
                daily_limit: 0,
                daily_used: 0,
                usage_date: today_now.to_string(),
                status: if used >= limit {
                    "quota_exceeded".to_string()
                } else {
                    "active".to_string()
                },
                cooldown_until: 0,
                last_status: "idle".to_string(),
                last_error: String::new(),
                last_latency_ms: 0,
                remote_remaining: None,
                remote_synced_at: None,
                priority: 0,
            });
        }
    }

    for (idx, k) in keys.iter_mut().enumerate() {
        let norm_prov = normalize_provider(&k.provider);
        k.provider = norm_prov.to_string();
        k.plan = normalize_plan(&k.plan).to_string();
        if k.credits_unit.trim().is_empty() {
            k.credits_unit = provider_credits_unit(norm_prov).to_string();
        }
        if let Some(ref custom_url) = k.base_url {
            if custom_url.trim().is_empty() || validate_base_url(custom_url).is_err() {
                k.base_url = None;
            }
        }
        if k.monthly_limit <= 0 {
            k.monthly_limit = provider_default_limit(norm_prov, &k.plan);
        }
        k.daily_limit = k.daily_limit.clamp(0, 1_000_000);
        if k.id.trim().is_empty() {
            k.id = format!("key_{}", idx + 1);
        }
        if k.label.trim().is_empty() {
            k.label = format!("Key #{}", idx + 1);
        }
        k.priority = k.priority.clamp(0, 100);
        if k.usage_month != month_now {
            k.usage_month = month_now.to_string();
            k.monthly_used = 0;
            if k.status == "quota_exceeded" {
                k.status = "active".to_string();
            }
        }
        if k.usage_date != today_now {
            k.usage_date = today_now.to_string();
            k.daily_used = 0;
        } else if k.daily_used < 0 {
            k.daily_used = 0;
        }
        if k.status == "active" && k.monthly_limit > 0 && k.monthly_used >= k.monthly_limit {
            k.status = "quota_exceeded".to_string();
        }
    }

    keys.truncate(MAX_KEYS);
    keys
}

fn save_key_pool(db: &Database, keys: &[StoredGatewayKey], month_now: &str) {
    let trimmed = &keys[..keys.len().min(MAX_KEYS)];
    if let Ok(serialized) = serde_json::to_string(trimmed) {
        let _ = db.set_setting("relay_api_keys_json", &serialized);
    }
    let primary_secret = trimmed
        .iter()
        .find(|k| k.status == "active")
        .or_else(|| trimmed.first())
        .map(|k| k.api_key.as_str())
        .unwrap_or("");
    let total_used: i64 = trimmed.iter().map(|k| k.monthly_used.max(0)).sum();
    let _ = db.set_setting("relay_api_key", primary_secret);
    let _ = db.set_setting("relay_api_usage_month", month_now);
    let _ = db.set_setting("relay_api_monthly_used", &total_used.to_string());
}

fn build_capability_coverage(pool: &[StoredGatewayKey]) -> serde_json::Value {
    const ALL_CAPS: &[&str] = &[
        "profiles",
        "posts",
        "reels",
        "stories",
        "highlights",
        "comments",
        "tagged_posts",
        "audience",
    ];
    let mut map = serde_json::Map::new();
    for cap in ALL_CAPS {
        let mut active_providers: BTreeSet<String> = BTreeSet::new();
        let mut active_keys: usize = 0;
        for k in pool {
            let daily_ok = k.daily_limit <= 0 || k.daily_used < k.daily_limit;
            let usable = k.status == "active"
                && daily_ok
                && (k.monthly_limit <= 0 || k.monthly_used < k.monthly_limit);
            if usable && provider_capabilities(&k.provider).contains(cap) {
                active_keys += 1;
                active_providers.insert(k.provider.clone());
            }
        }
        let prov_vec: Vec<String> = active_providers.into_iter().collect();
        map.insert(
            (*cap).to_string(),
            json!({
                "covered": active_keys > 0,
                "active_key_count": active_keys,
                "active_providers": prov_vec,
            }),
        );
    }
    serde_json::Value::Object(map)
}

pub fn build_gateway_snapshot(db: &Database) -> serde_json::Value {
    let get_str = |k: &str| -> String {
        db.get_setting(k).unwrap_or(None).unwrap_or_default()
    };
    let get_bool = |k: &str, def: bool| -> bool {
        db.get_setting(k)
            .unwrap_or(None)
            .map(|v| !matches!(v.trim().to_lowercase().as_str(), "0" | "false" | "no" | "off"))
            .unwrap_or(def)
    };

    let month_now = Utc::now().format("%Y-%m").to_string();
    let today_now = Utc::now().format("%Y-%m-%d").to_string();
    let mode = normalize_mode(&get_str("relay_api_mode"));
    let plan = normalize_plan(&get_str("relay_api_plan"));
    let raw_url = get_str("relay_api_base_url");
    let trimmed_url = raw_url.trim().trim_end_matches('/');
    let base_url = if trimmed_url.is_empty() || trimmed_url.eq_ignore_ascii_case(DEFAULT_BASE_URL) {
        String::new()
    } else {
        validate_base_url(trimmed_url).unwrap_or_default()
    };

    let pool = load_key_pool(db, &month_now, &today_now, plan);
    let has_key = !pool.is_empty();
    let active_key_count = pool
        .iter()
        .filter(|k| {
            k.status == "active"
                && (k.monthly_limit <= 0 || k.monthly_used < k.monthly_limit)
                && (k.daily_limit <= 0 || k.daily_used < k.daily_limit)
        })
        .count();
    let daily_limited_key_count = pool
        .iter()
        .filter(|k| {
            k.status == "active"
                && (k.monthly_limit <= 0 || k.monthly_used < k.monthly_limit)
                && k.daily_limit > 0
                && k.daily_used >= k.daily_limit
        })
        .count();
    let exhausted_key_count = pool.iter().filter(|k| k.status == "quota_exceeded").count();
    let invalid_key_count = pool.iter().filter(|k| k.status == "invalid_key").count();
    let paused_key_count = pool.iter().filter(|k| k.status == "paused").count();

    let monthly_used: i64 = pool.iter().map(|k| k.monthly_used.max(0)).sum();
    let monthly_limit: i64 = if pool.is_empty() {
        plan_monthly_limit(plan)
    } else {
        pool.iter().map(|k| k.monthly_limit.max(1)).sum()
    };

    let primary_masked = pool
        .iter()
        .find(|k| k.status == "active" && (k.daily_limit <= 0 || k.daily_used < k.daily_limit))
        .or_else(|| pool.first())
        .map(|k| mask_api_key(&k.api_key))
        .unwrap_or_default();

    // NEVER return raw api_key in HTTP responses — masked suffix only
    let masked_keys: Vec<serde_json::Value> = pool
        .iter()
        .map(|k| {
            let effective_url = k
                .base_url
                .as_deref()
                .filter(|s| !s.trim().is_empty())
                .unwrap_or_else(|| {
                    if k.provider == "custom" {
                        base_url.as_str()
                    } else if k.provider == "scraperapi" {
                        if !base_url.is_empty() {
                            base_url.as_str()
                        } else {
                            DEFAULT_BASE_URL
                        }
                    } else {
                        provider_default_base_url(&k.provider)
                    }
                });
            let is_daily_limit_reached = k.daily_limit > 0 && k.daily_used >= k.daily_limit;
            json!({
                "id": k.id,
                "label": k.label,
                "key_masked": mask_api_key(&k.api_key),
                "provider": k.provider,
                "base_url": effective_url,
                "plan": k.plan,
                "credits_unit": k.credits_unit,
                "monthly_used": k.monthly_used,
                "monthly_limit": k.monthly_limit,
                "daily_limit": k.daily_limit,
                "daily_used": k.daily_used,
                "usage_date": k.usage_date,
                "is_daily_limit_reached": is_daily_limit_reached,
                "supports_zero_credit_sync": provider_supports_zero_credit_sync(&k.provider),
                "status": k.status,
                "cooldown_until": k.cooldown_until,
                "last_status": k.last_status,
                "last_error": if k.last_error.is_empty() { serde_json::Value::Null } else { json!(k.last_error) },
                "last_latency_ms": k.last_latency_ms,
                "remote_remaining": k.remote_remaining,
                "remote_synced_at": k.remote_synced_at,
                "priority": k.priority,
                "capabilities": provider_capabilities(&k.provider),
            })
        })
        .collect();

    let last_status = {
        let s = get_str("relay_last_status");
        if s.is_empty() { "idle".to_string() } else { s }
    };
    let last_error = get_str("relay_last_error");
    let last_latency_ms = get_str("relay_last_latency_ms")
        .parse::<i64>()
        .unwrap_or(0)
        .max(0);
    let last_checked_at = get_str("relay_last_checked_at");

    json!({
        "has_key": has_key,
        "key_masked": primary_masked,
        "keys": masked_keys,
        "max_keys": MAX_KEYS,
        "active_key_count": active_key_count,
        "daily_limited_key_count": daily_limited_key_count,
        "exhausted_key_count": exhausted_key_count,
        "invalid_key_count": invalid_key_count,
        "paused_key_count": paused_key_count,
        "mode": mode,
        "plan": plan,
        "base_url": base_url,
        "monthly_used": monthly_used,
        "monthly_limit": monthly_limit,
        "usage_month": month_now,
        "is_operational": active_key_count > 0 && mode != "off",
        "features": {
            "stories": get_bool("relay_feat_stories", true),
            "comments": get_bool("relay_feat_comments", true),
            "profiles": get_bool("relay_feat_profiles", true),
            "posts": get_bool("relay_feat_posts", true),
            "audience": get_bool("relay_feat_audience", true),
        },
        "providers_catalog": providers_catalog_json(),
        "capability_coverage": build_capability_coverage(&pool),
        "last_status": last_status,
        "last_error": if last_error.is_empty() { serde_json::Value::Null } else { json!(last_error) },
        "last_latency_ms": last_latency_ms,
        "last_checked_at": if last_checked_at.is_empty() { serde_json::Value::Null } else { json!(last_checked_at) },
    })
}

pub async fn get_gateway(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    (
        StatusCode::OK,
        Json(json!({
            "status": "ok",
            "gateway": build_gateway_snapshot(&state.db)
        })),
    )
}

pub async fn update_gateway(
    State(state): State<Arc<AppState>>,
    Json(payload): Json<UpdateGatewayPayload>,
) -> impl IntoResponse {
    if let Some(ref raw_url) = payload.base_url {
        let trimmed = raw_url.trim();
        if trimmed.is_empty() {
            let _ = state.db.set_setting("relay_api_base_url", "");
        } else {
            match validate_base_url(trimmed) {
                Ok(valid) => {
                    let _ = state.db.set_setting("relay_api_base_url", &valid);
                }
                Err(err_msg) => {
                    return (
                        StatusCode::BAD_REQUEST,
                        Json(json!({
                            "status": "error",
                            "message": err_msg
                        })),
                    );
                }
            }
        }
    }

    let month_now = Utc::now().format("%Y-%m").to_string();
    let today_now = Utc::now().format("%Y-%m-%d").to_string();
    let default_plan = normalize_plan(
        &state
            .db
            .get_setting("relay_api_plan")
            .unwrap_or(None)
            .unwrap_or_default(),
    );
    let mut pool = load_key_pool(&state.db, &month_now, &today_now, default_plan);
    let mut pool_dirty = false;

    if payload.clear_api_key.unwrap_or(false) {
        pool.clear();
        pool_dirty = true;
        let _ = state.db.set_setting("relay_last_status", "idle");
        let _ = state.db.set_setting("relay_last_error", "");
        let _ = state.db.set_setting("relay_last_latency_ms", "0");
    } else if let Some(ref add) = payload.add_key {
        let trimmed = add.api_key.trim();
        if trimmed.is_empty() || trimmed.starts_with("•••") {
            return (
                StatusCode::BAD_REQUEST,
                Json(json!({ "status": "error", "message": "API key cannot be empty" })),
            );
        }
        if pool.len() >= MAX_KEYS {
            return (
                StatusCode::BAD_REQUEST,
                Json(json!({
                    "status": "error",
                    "message": format!("Maximum number of API keys reached ({})", MAX_KEYS)
                })),
            );
        }
        if pool.iter().any(|k| k.api_key == trimmed) {
            return (
                StatusCode::BAD_REQUEST,
                Json(json!({ "status": "error", "message": "This API key is already in the pool" })),
            );
        }

        let provider = add
            .provider
            .as_deref()
            .map(|s| s.trim())
            .filter(|s| !s.is_empty())
            .map(normalize_provider)
            .or_else(|| detect_provider_from_key(trimmed))
            .unwrap_or("scraperapi");

        let custom_base_url = if let Some(ref raw_u) = add.base_url {
            let t = raw_u.trim();
            if t.is_empty() {
                None
            } else {
                match validate_base_url(t) {
                    Ok(valid) => Some(valid),
                    Err(err_msg) => {
                        return (
                            StatusCode::BAD_REQUEST,
                            Json(json!({ "status": "error", "message": err_msg })),
                        );
                    }
                }
            }
        } else {
            None
        };

        let plan = normalize_plan(add.plan.as_deref().unwrap_or(default_plan));
        let monthly_limit = add
            .monthly_limit
            .filter(|&v| v > 0)
            .map(|v| v.clamp(1, 10_000_000))
            .unwrap_or_else(|| provider_default_limit(provider, plan));
        let daily_limit = add.daily_limit.unwrap_or(0).clamp(0, 1_000_000);
        let priority = add.priority.unwrap_or(0).clamp(0, 100);
        let label = add
            .label
            .as_deref()
            .map(|s| s.trim())
            .filter(|s| !s.is_empty())
            .map(|s| s.chars().take(40).collect::<String>())
            .unwrap_or_else(|| format!("{} #{}", provider.to_uppercase(), pool.len() + 1));
        let new_id = format!("key_{}", Utc::now().timestamp_millis());
        pool.push(StoredGatewayKey {
            id: new_id,
            label,
            api_key: trimmed.to_string(),
            provider: provider.to_string(),
            base_url: custom_base_url,
            plan: plan.to_string(),
            credits_unit: provider_credits_unit(provider).to_string(),
            monthly_limit,
            monthly_used: 0,
            usage_month: month_now.clone(),
            daily_limit,
            daily_used: 0,
            usage_date: today_now.clone(),
            status: "active".to_string(),
            cooldown_until: 0,
            last_status: "idle".to_string(),
            last_error: String::new(),
            last_latency_ms: 0,
            remote_remaining: None,
            remote_synced_at: None,
            priority,
        });
        pool_dirty = true;
        let cur_mode = state
            .db
            .get_setting("relay_api_mode")
            .unwrap_or(None)
            .unwrap_or_default();
        if cur_mode.is_empty() || cur_mode == "off" {
            let _ = state.db.set_setting("relay_api_mode", "fallback");
        }
    } else if let Some(ref key) = payload.api_key {
        let trimmed = key.trim();
        if !trimmed.is_empty() && !trimmed.starts_with("•••") {
            if let Some(existing) = pool.iter_mut().find(|k| k.api_key == trimmed) {
                existing.status = "active".to_string();
                existing.last_error.clear();
            } else if pool.len() < MAX_KEYS {
                let plan = normalize_plan(payload.plan.as_deref().unwrap_or(default_plan));
                let provider = detect_provider_from_key(trimmed).unwrap_or("scraperapi");
                pool.push(StoredGatewayKey {
                    id: format!("key_{}", Utc::now().timestamp_millis()),
                    label: format!("Key #{}", pool.len() + 1),
                    api_key: trimmed.to_string(),
                    provider: provider.to_string(),
                    base_url: None,
                    plan: plan.to_string(),
                    credits_unit: provider_credits_unit(provider).to_string(),
                    monthly_limit: provider_default_limit(provider, plan),
                    monthly_used: 0,
                    usage_month: month_now.clone(),
                    daily_limit: 0,
                    daily_used: 0,
                    usage_date: today_now.clone(),
                    status: "active".to_string(),
                    cooldown_until: 0,
                    last_status: "idle".to_string(),
                    last_error: String::new(),
                    last_latency_ms: 0,
                    remote_remaining: None,
                    remote_synced_at: None,
                    priority: 0,
                });
            }
            pool_dirty = true;
            let cur_mode = state
                .db
                .get_setting("relay_api_mode")
                .unwrap_or(None)
                .unwrap_or_default();
            if cur_mode.is_empty() || cur_mode == "off" {
                let _ = state.db.set_setting("relay_api_mode", "fallback");
            }
        }
    }

    if let Some(ref remove_id) = payload.remove_key_id {
        let before = pool.len();
        pool.retain(|k| k.id != *remove_id);
        if pool.len() != before {
            pool_dirty = true;
        }
    }

    if let Some(ref toggle_id) = payload.toggle_pause_key_id {
        if let Some(slot) = pool.iter_mut().find(|k| k.id == *toggle_id) {
            if slot.status == "paused" {
                slot.status = if slot.monthly_used >= slot.monthly_limit {
                    "quota_exceeded".to_string()
                } else {
                    "active".to_string()
                };
            } else {
                slot.status = "paused".to_string();
            }
            pool_dirty = true;
        }
    }

    if let Some(ref reset_id) = payload.reset_key_id {
        if let Some(slot) = pool.iter_mut().find(|k| k.id == *reset_id) {
            slot.monthly_used = 0;
            slot.usage_month = month_now.clone();
            slot.daily_used = 0;
            slot.usage_date = today_now.clone();
            slot.cooldown_until = 0;
            slot.last_error.clear();
            slot.last_status = "idle".to_string();
            if slot.status != "paused" {
                slot.status = "active".to_string();
            }
            pool_dirty = true;
        }
    }

    if let Some(ref upd_plan) = payload.update_key_plan {
        if let Some(ref raw_base) = upd_plan.base_url {
            let trimmed_base = raw_base.trim();
            if !trimmed_base.is_empty() {
                if let Err(err_msg) = validate_base_url(trimmed_base) {
                    return (
                        StatusCode::BAD_REQUEST,
                        Json(json!({ "status": "error", "message": err_msg })),
                    );
                }
            }
        }
        if let Some(slot) = pool.iter_mut().find(|k| k.id == upd_plan.id) {
            if let Some(ref raw_label) = upd_plan.label {
                let trimmed_label = raw_label.trim();
                if !trimmed_label.is_empty() {
                    slot.label = trimmed_label.chars().take(40).collect();
                }
            }
            if let Some(ref raw_prov) = upd_plan.provider {
                let norm_p = normalize_provider(raw_prov);
                if norm_p != slot.provider {
                    slot.provider = norm_p.to_string();
                    slot.credits_unit = provider_credits_unit(norm_p).to_string();
                    slot.remote_remaining = None;
                    slot.remote_synced_at = None;
                    if norm_p != "custom" && norm_p != "scraperapi" {
                        slot.base_url = None;
                    }
                    if slot.status == "invalid_key" {
                        slot.status = "active".to_string();
                        slot.last_error.clear();
                    }
                }
            }
            if let Some(ref raw_base) = upd_plan.base_url {
                let trimmed_base = raw_base.trim();
                if trimmed_base.is_empty() {
                    slot.base_url = None;
                } else if let Ok(valid) = validate_base_url(trimmed_base) {
                    slot.base_url = Some(valid);
                }
            }
            if let Some(prio) = upd_plan.priority {
                slot.priority = prio.clamp(0, 100);
            }
            if let Some(dlim) = upd_plan.daily_limit {
                slot.daily_limit = dlim.clamp(0, 1_000_000);
            }
            let explicit_limit = upd_plan
                .monthly_limit
                .filter(|&v| v > 0)
                .map(|v| v.clamp(1, 10_000_000));
            if let Some(ref raw_plan) = upd_plan.plan {
                let p = normalize_plan(raw_plan);
                slot.plan = p.to_string();
                slot.monthly_limit = explicit_limit
                    .unwrap_or_else(|| provider_default_limit(&slot.provider, p));
            } else if let Some(lim) = explicit_limit {
                slot.monthly_limit = lim;
                slot.plan = match lim {
                    50_000 => "pro".to_string(),
                    250_000 => "ultra".to_string(),
                    1_000_000 => "mega".to_string(),
                    v if v == provider_default_limit(&slot.provider, "free") => "free".to_string(),
                    _ => "custom".to_string(),
                };
            }
            if slot.status == "quota_exceeded" && slot.monthly_used < slot.monthly_limit {
                slot.status = "active".to_string();
                slot.cooldown_until = 0;
                slot.last_error.clear();
            }
            pool_dirty = true;
        }
    }

    if let Some(ref upd_prio) = payload.update_key_priority {
        if let Some(slot) = pool.iter_mut().find(|k| k.id == upd_prio.id) {
            slot.priority = upd_prio.priority.clamp(0, 100);
            pool_dirty = true;
        }
    }

    if let Some(ref mode) = payload.mode {
        let _ = state.db.set_setting("relay_api_mode", normalize_mode(mode));
    }

    if let Some(ref plan) = payload.plan {
        let norm = normalize_plan(plan);
        let _ = state.db.set_setting("relay_api_plan", norm);
        if pool.len() == 1 {
            pool[0].plan = norm.to_string();
            pool[0].monthly_limit = provider_default_limit(&pool[0].provider, norm);
            if pool[0].status == "quota_exceeded" && pool[0].monthly_used < pool[0].monthly_limit {
                pool[0].status = "active".to_string();
            }
            pool_dirty = true;
        }
    }

    if let Some(ref feats) = payload.features {
        if let Some(v) = feats.stories {
            let _ = state.db.set_setting("relay_feat_stories", if v { "true" } else { "false" });
        }
        if let Some(v) = feats.comments {
            let _ = state.db.set_setting("relay_feat_comments", if v { "true" } else { "false" });
        }
        if let Some(v) = feats.profiles {
            let _ = state.db.set_setting("relay_feat_profiles", if v { "true" } else { "false" });
        }
        if let Some(v) = feats.posts {
            let _ = state.db.set_setting("relay_feat_posts", if v { "true" } else { "false" });
        }
        if let Some(v) = feats.audience {
            let _ = state.db.set_setting("relay_feat_audience", if v { "true" } else { "false" });
        }
    }

    if payload.reset_usage.unwrap_or(false) {
        for slot in pool.iter_mut() {
            slot.monthly_used = 0;
            slot.usage_month = month_now.clone();
            slot.daily_used = 0;
            slot.usage_date = today_now.clone();
            slot.cooldown_until = 0;
            slot.last_error.clear();
            if slot.status == "quota_exceeded" {
                slot.status = "active".to_string();
            }
        }
        pool_dirty = true;
    }

    if pool_dirty {
        save_key_pool(&state.db, &pool, &month_now);
    }

    (
        StatusCode::OK,
        Json(json!({
            "status": "ok",
            "gateway": build_gateway_snapshot(&state.db)
        })),
    )
}

pub async fn test_gateway(
    State(state): State<Arc<AppState>>,
    body: Option<Json<TestGatewayPayload>>,
) -> impl IntoResponse {
    let (probe, key_id, live_probe) = match body {
        Some(Json(p)) => {
            let pr = p
                .probe_username
                .map(|s| s.trim().trim_start_matches('@').to_string())
                .filter(|s| !s.is_empty() && s.chars().all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '_'))
                .unwrap_or_else(|| "instagram".to_string());
            let kid = p
                .key_id
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty() && s.len() <= 64);
            (pr, kid, p.live_probe.unwrap_or(false))
        }
        None => ("instagram".to_string(), None, false),
    };

    match state
        .scheduler
        .worker
        .test_relay_gateway(&probe, key_id.as_deref(), live_probe)
        .await
    {
        Ok(report) => (
            StatusCode::OK,
            Json(json!({
                "status": "ok",
                "result": report,
                "gateway": build_gateway_snapshot(&state.db)
            })),
        ),
        Err(err) => (
            StatusCode::OK,
            Json(json!({
                "status": "error",
                "result": {
                    "ok": false,
                    "status": "API_ERROR",
                    "http_code": 0,
                    "latency_ms": 0,
                    "message": err.to_string(),
                    "sample_username": null,
                    "provider": null,
                    "zero_credit": false,
                    "remote_remaining": null
                },
                "gateway": build_gateway_snapshot(&state.db)
            })),
        ),
    }
}

pub async fn sync_gateway_quotas(
    State(state): State<Arc<AppState>>,
    body: Option<Json<SyncQuotasPayload>>,
) -> impl IntoResponse {
    let key_id = body.and_then(|Json(p)| {
        p.key_id
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty() && s.len() <= 64)
    });

    match state
        .scheduler
        .worker
        .sync_relay_quotas(key_id.as_deref())
        .await
    {
        Ok(sync_res) => (
            StatusCode::OK,
            Json(json!({
                "status": "ok",
                "synced": sync_res.synced,
                "results": sync_res.results,
                "gateway": build_gateway_snapshot(&state.db)
            })),
        ),
        Err(err) => (
            StatusCode::OK,
            Json(json!({
                "status": "error",
                "synced": 0,
                "results": [],
                "message": err.to_string(),
                "gateway": build_gateway_snapshot(&state.db)
            })),
        ),
    }
}
