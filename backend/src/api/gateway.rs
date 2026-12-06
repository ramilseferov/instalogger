use axum::{
    extract::State,
    http::StatusCode,
    response::IntoResponse,
    Json,
};
use chrono::Utc;
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::net::IpAddr;
use std::sync::Arc;

use crate::api::AppState;
use crate::db::Database;

pub const DEFAULT_BASE_URL: &str = "https://scraperapi.to/scrape/instagram-scraper";
pub const MAX_KEYS: usize = 10;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StoredGatewayKey {
    pub id: String,
    pub label: String,
    pub api_key: String,
    #[serde(default = "default_plan")]
    pub plan: String,
    #[serde(default = "default_monthly_limit")]
    pub monthly_limit: i64,
    #[serde(default)]
    pub monthly_used: i64,
    #[serde(default)]
    pub usage_month: String,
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
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpdateKeyPlanPayload {
    pub id: String,
    pub plan: String,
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

fn load_key_pool(db: &Database, month_now: &str, default_plan: &str) -> Vec<StoredGatewayKey> {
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
            keys.push(StoredGatewayKey {
                id: "key_primary".to_string(),
                label: "Primary Key".to_string(),
                api_key: legacy.trim().to_string(),
                plan: plan.to_string(),
                monthly_limit: plan_monthly_limit(plan),
                monthly_used: used,
                usage_month: month_now.to_string(),
                status: if used >= plan_monthly_limit(plan) {
                    "quota_exceeded".to_string()
                } else {
                    "active".to_string()
                },
                cooldown_until: 0,
                last_status: "idle".to_string(),
                last_error: String::new(),
                last_latency_ms: 0,
            });
        }
    }

    for (idx, k) in keys.iter_mut().enumerate() {
        k.plan = normalize_plan(&k.plan).to_string();
        if k.monthly_limit <= 0 {
            k.monthly_limit = plan_monthly_limit(&k.plan);
        }
        if k.id.trim().is_empty() {
            k.id = format!("key_{}", idx + 1);
        }
        if k.label.trim().is_empty() {
            k.label = format!("Key #{}", idx + 1);
        }
        if k.usage_month != month_now {
            k.usage_month = month_now.to_string();
            k.monthly_used = 0;
            if k.status == "quota_exceeded" {
                k.status = "active".to_string();
            }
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
    let mode = normalize_mode(&get_str("relay_api_mode"));
    let plan = normalize_plan(&get_str("relay_api_plan"));
    let raw_url = get_str("relay_api_base_url");
    let base_url = if raw_url.trim().is_empty() {
        DEFAULT_BASE_URL.to_string()
    } else {
        validate_base_url(&raw_url).unwrap_or_else(|_| DEFAULT_BASE_URL.to_string())
    };

    let pool = load_key_pool(db, &month_now, plan);
    let has_key = !pool.is_empty();
    let active_key_count = pool
        .iter()
        .filter(|k| k.status == "active" && k.monthly_used < k.monthly_limit)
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
        .find(|k| k.status == "active")
        .or_else(|| pool.first())
        .map(|k| mask_api_key(&k.api_key))
        .unwrap_or_default();

    // NEVER return raw api_key in HTTP responses — masked suffix only
    let masked_keys: Vec<serde_json::Value> = pool
        .iter()
        .map(|k| {
            json!({
                "id": k.id,
                "label": k.label,
                "key_masked": mask_api_key(&k.api_key),
                "plan": k.plan,
                "monthly_used": k.monthly_used,
                "monthly_limit": k.monthly_limit,
                "status": k.status,
                "cooldown_until": k.cooldown_until,
                "last_status": k.last_status,
                "last_error": if k.last_error.is_empty() { serde_json::Value::Null } else { json!(k.last_error) },
                "last_latency_ms": k.last_latency_ms,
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
        "active_key_count": active_key_count,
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
        let target = if trimmed.is_empty() {
            DEFAULT_BASE_URL
        } else {
            trimmed
        };
        match validate_base_url(target) {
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

    let month_now = Utc::now().format("%Y-%m").to_string();
    let default_plan = normalize_plan(
        &state
            .db
            .get_setting("relay_api_plan")
            .unwrap_or(None)
            .unwrap_or_default(),
    );
    let mut pool = load_key_pool(&state.db, &month_now, default_plan);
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
                Json(json!({ "status": "error", "message": "Maximum number of API keys reached (10)" })),
            );
        }
        if pool.iter().any(|k| k.api_key == trimmed) {
            return (
                StatusCode::BAD_REQUEST,
                Json(json!({ "status": "error", "message": "This API key is already in the pool" })),
            );
        }
        let plan = normalize_plan(add.plan.as_deref().unwrap_or(default_plan));
        let label = add
            .label
            .as_deref()
            .map(|s| s.trim())
            .filter(|s| !s.is_empty())
            .map(|s| s.chars().take(40).collect::<String>())
            .unwrap_or_else(|| format!("Key #{}", pool.len() + 1));
        let new_id = format!("key_{}", Utc::now().timestamp_millis());
        pool.push(StoredGatewayKey {
            id: new_id,
            label,
            api_key: trimmed.to_string(),
            plan: plan.to_string(),
            monthly_limit: plan_monthly_limit(plan),
            monthly_used: 0,
            usage_month: month_now.clone(),
            status: "active".to_string(),
            cooldown_until: 0,
            last_status: "idle".to_string(),
            last_error: String::new(),
            last_latency_ms: 0,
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
                pool.push(StoredGatewayKey {
                    id: format!("key_{}", Utc::now().timestamp_millis()),
                    label: format!("Key #{}", pool.len() + 1),
                    api_key: trimmed.to_string(),
                    plan: plan.to_string(),
                    monthly_limit: plan_monthly_limit(plan),
                    monthly_used: 0,
                    usage_month: month_now.clone(),
                    status: "active".to_string(),
                    cooldown_until: 0,
                    last_status: "idle".to_string(),
                    last_error: String::new(),
                    last_latency_ms: 0,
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
        if let Some(slot) = pool.iter_mut().find(|k| k.id == upd_plan.id) {
            let p = normalize_plan(&upd_plan.plan);
            slot.plan = p.to_string();
            slot.monthly_limit = plan_monthly_limit(p);
            if slot.status == "quota_exceeded" && slot.monthly_used < slot.monthly_limit {
                slot.status = "active".to_string();
            }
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
            pool[0].monthly_limit = plan_monthly_limit(norm);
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
    let (probe, key_id) = match body {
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
            (pr, kid)
        }
        None => ("instagram".to_string(), None),
    };

    match state
        .scheduler
        .worker
        .test_relay_gateway(&probe, key_id.as_deref())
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
                    "sample_username": null
                },
                "gateway": build_gateway_snapshot(&state.db)
            })),
        ),
    }
}
