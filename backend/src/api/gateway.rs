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

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GatewayFeaturesPayload {
    pub stories: Option<bool>,
    pub comments: Option<bool>,
    pub profiles: Option<bool>,
    pub audience: Option<bool>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpdateGatewayPayload {
    pub api_key: Option<String>,
    pub clear_api_key: Option<bool>,
    pub mode: Option<String>,
    pub plan: Option<String>,
    pub base_url: Option<String>,
    pub features: Option<GatewayFeaturesPayload>,
    pub reset_usage: Option<bool>,
}

#[derive(Debug, Clone, Deserialize, Default)]
pub struct TestGatewayPayload {
    pub probe_username: Option<String>,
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

    let raw_key = get_str("relay_api_key");
    let has_key = !raw_key.trim().is_empty();
    let mode = normalize_mode(&get_str("relay_api_mode"));
    let plan = normalize_plan(&get_str("relay_api_plan"));
    let raw_url = get_str("relay_api_base_url");
    let base_url = if raw_url.trim().is_empty() {
        DEFAULT_BASE_URL.to_string()
    } else {
        validate_base_url(&raw_url).unwrap_or_else(|_| DEFAULT_BASE_URL.to_string())
    };

    let month_now = Utc::now().format("%Y-%m").to_string();
    let stored_month = get_str("relay_api_usage_month");
    let monthly_used = if stored_month == month_now {
        get_str("relay_api_monthly_used")
            .parse::<i64>()
            .unwrap_or(0)
            .max(0)
    } else {
        0
    };
    let monthly_limit = plan_monthly_limit(plan);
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
        "key_masked": mask_api_key(&raw_key),
        "mode": mode,
        "plan": plan,
        "base_url": base_url,
        "monthly_used": monthly_used,
        "monthly_limit": monthly_limit,
        "usage_month": month_now,
        "is_operational": has_key && mode != "off" && monthly_used < monthly_limit,
        "features": {
            "stories": get_bool("relay_feat_stories", true),
            "comments": get_bool("relay_feat_comments", true),
            "profiles": get_bool("relay_feat_profiles", true),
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

    if payload.clear_api_key.unwrap_or(false) {
        let _ = state.db.set_setting("relay_api_key", "");
        let _ = state.db.set_setting("relay_last_status", "idle");
        let _ = state.db.set_setting("relay_last_error", "");
        let _ = state.db.set_setting("relay_last_latency_ms", "0");
    } else if let Some(ref key) = payload.api_key {
        let trimmed = key.trim();
        if !trimmed.is_empty() && !trimmed.starts_with("•••") {
            let _ = state.db.set_setting("relay_api_key", trimmed);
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

    if let Some(ref mode) = payload.mode {
        let _ = state.db.set_setting("relay_api_mode", normalize_mode(mode));
    }

    if let Some(ref plan) = payload.plan {
        let _ = state.db.set_setting("relay_api_plan", normalize_plan(plan));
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
        if let Some(v) = feats.audience {
            let _ = state.db.set_setting("relay_feat_audience", if v { "true" } else { "false" });
        }
    }

    if payload.reset_usage.unwrap_or(false) {
        let month_now = Utc::now().format("%Y-%m").to_string();
        let _ = state.db.set_setting("relay_api_usage_month", &month_now);
        let _ = state.db.set_setting("relay_api_monthly_used", "0");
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
    let probe = body
        .and_then(|Json(p)| p.probe_username)
        .map(|s| s.trim().trim_start_matches('@').to_string())
        .filter(|s| !s.is_empty() && s.chars().all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '_'))
        .unwrap_or_else(|| "instagram".to_string());

    match state.scheduler.worker.test_relay_gateway(&probe).await {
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
