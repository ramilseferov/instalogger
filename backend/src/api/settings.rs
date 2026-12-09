use axum::{
    extract::State,
    http::StatusCode,
    response::IntoResponse,
    Json,
};
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::sync::Arc;

use crate::api::AppState;

#[derive(Serialize, Deserialize)]
pub struct SettingsPayload {
    pub enable_termux_api: Option<bool>,
    pub telegram_bot_token: Option<String>,
    pub telegram_chat_id: Option<String>,
    pub notification_language: Option<String>,
    pub session_cookie: Option<String>,
    pub clear_session_cookie: Option<bool>,
    pub pool_mode: Option<String>,
    pub pool_fixed_threshold: Option<i64>,
    pub pool_percent_threshold: Option<f64>,
    pub pool_digest_minutes: Option<i64>,
    pub pool_cooldown_minutes: Option<i64>,
    pub pool_anti_flicker: Option<bool>,
    pub pool_spike_alert: Option<bool>,
    pub pool_apply_following: Option<bool>,
    pub pool_suppress_logs: Option<bool>,
    pub list_completeness_guard: Option<bool>,
    pub archiver_speed_preset: Option<String>,
    pub download_workers: Option<i64>,
    pub max_posts_sync_limit: Option<i64>,
    pub yt_dlp_enabled: Option<bool>,
    pub yt_dlp_quality: Option<String>,
    pub auto_download_media: Option<bool>,
    pub reposts_enabled: Option<bool>,
    pub reposts_reuse_archives: Option<bool>,
    pub reposts_cache_on_open: Option<bool>,
    pub reposts_cache_max_mb: Option<i64>,
    pub reposts_cache_retention_days: Option<i64>,
    pub reposts_notify_new: Option<bool>,
    pub reposts_notify_vanished: Option<bool>,
    pub log_max_entries: Option<i64>,
    pub log_min_level: Option<String>,
    pub comment_archive_concurrency: Option<i64>,
    pub comment_archive_max_per_post: Option<i64>,
}

pub async fn get_settings(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let get_bool = |k: &str, def: bool| -> bool {
        state
            .db
            .get_setting(k)
            .unwrap_or(None)
            .map(|v| v == "true")
            .unwrap_or(def)
    };
    let get_i64 = |k: &str, def: i64| -> i64 {
        state
            .db
            .get_setting(k)
            .unwrap_or(None)
            .and_then(|v| v.parse::<i64>().ok())
            .unwrap_or(def)
    };
    let get_f64 = |k: &str, def: f64| -> f64 {
        state
            .db
            .get_setting(k)
            .unwrap_or(None)
            .and_then(|v| v.parse::<f64>().ok())
            .unwrap_or(def)
    };

    let termux = get_bool("enable_termux_api", true);
    let tg_token = state.db.get_setting("telegram_bot_token").unwrap_or(None).unwrap_or_default();
    let tg_chat = state.db.get_setting("telegram_chat_id").unwrap_or(None).unwrap_or_default();
    let notif_lang = state
        .db
        .get_setting("notification_language")
        .unwrap_or(None)
        .unwrap_or_else(|| "en".to_string());
    let pool_mode = state
        .db
        .get_setting("pool_mode")
        .unwrap_or(None)
        .unwrap_or_else(|| "OFF".to_string());

    let archiver_speed_preset = state
        .db
        .get_setting("archiver_speed_preset")
        .unwrap_or(None)
        .unwrap_or_else(|| "BALANCED".to_string());
    let yt_dlp_quality = state
        .db
        .get_setting("yt_dlp_quality")
        .unwrap_or(None)
        .unwrap_or_else(|| "BEST".to_string());
    let yt_dlp_available = std::process::Command::new("sh")
        .arg("-c")
        .arg("command -v yt-dlp >/dev/null 2>&1")
        .status()
        .map(|s| s.success())
        .unwrap_or(false);

    let session_exists = has_valid_session_cookie_file("sessions/instagram_session.json");

    (
        StatusCode::OK,
        Json(json!({
            "status": "ok",
            "settings": {
                "enable_termux_api": termux,
                "telegram_bot_token": if tg_token.is_empty() { "" } else { "••••••••" },
                "telegram_chat_id": tg_chat,
                "notification_language": notif_lang,
                "has_session_cookie": session_exists,
                "pool_mode": pool_mode,
                "pool_fixed_threshold": get_i64("pool_fixed_threshold", 50),
                "pool_percent_threshold": get_f64("pool_percent_threshold", 0.5),
                "pool_digest_minutes": get_i64("pool_digest_minutes", 0),
                "pool_cooldown_minutes": get_i64("pool_cooldown_minutes", 0),
                "pool_anti_flicker": get_bool("pool_anti_flicker", true),
                "pool_spike_alert": get_bool("pool_spike_alert", true),
                "pool_apply_following": get_bool("pool_apply_following", false),
                "pool_suppress_logs": get_bool("pool_suppress_logs", true),
                "list_completeness_guard": get_bool("list_completeness_guard", true),
                "archiver_speed_preset": archiver_speed_preset,
                "download_workers": get_i64("download_workers", 4),
                "max_posts_sync_limit": get_i64("max_posts_sync_limit", 50),
                "yt_dlp_enabled": get_bool("yt_dlp_enabled", true),
                "yt_dlp_quality": yt_dlp_quality,
                "auto_download_media": get_bool("auto_download_media", true),
                "yt_dlp_available": yt_dlp_available,
                "reposts_enabled": get_bool("reposts_enabled", true),
                "reposts_reuse_archives": get_bool("reposts_reuse_archives", true),
                "reposts_cache_on_open": get_bool("reposts_cache_on_open", true),
                "reposts_cache_max_mb": get_i64("reposts_cache_max_mb", 250),
                "reposts_cache_retention_days": get_i64("reposts_cache_retention_days", 30),
                "reposts_notify_new": get_bool("reposts_notify_new", true),
                "reposts_notify_vanished": get_bool("reposts_notify_vanished", true),
                "log_max_entries": get_i64("log_max_entries", crate::api::dev_logs::current_max_entries() as i64),
                "log_min_level": state.db.get_setting("log_min_level").unwrap_or(None).unwrap_or_else(|| crate::api::dev_logs::current_min_level().to_string()),
                "comment_archive_concurrency": get_i64("comment_archive_concurrency", 2),
                "comment_archive_max_per_post": get_i64("comment_archive_max_per_post", 500),
                "relay_gateway": crate::api::gateway::build_gateway_snapshot(&state.db),
            }
        })),
    )
}

pub async fn update_settings(
    State(state): State<Arc<AppState>>,
    Json(payload): Json<SettingsPayload>,
) -> impl IntoResponse {
    if let Some(termux) = payload.enable_termux_api {
        let _ = state.db.set_setting("enable_termux_api", &termux.to_string());
    }
    if let Some(token) = payload.telegram_bot_token {
        if !token.starts_with("•••") {
            let _ = state.db.set_setting("telegram_bot_token", &token);
        }
    }
    if let Some(chat_id) = payload.telegram_chat_id {
        let _ = state.db.set_setting("telegram_chat_id", &chat_id);
    }
    if let Some(lang) = payload.notification_language {
        let primary = lang.trim().to_lowercase();
        let primary = primary.split(['-', '_']).next().unwrap_or("en");
        let normalized = match primary {
            "az" | "tr" | "en" | "ru" | "es" | "zh" | "de" | "fr" => primary,
            _ => "en",
        };
        let _ = state.db.set_setting("notification_language", normalized);
    }
    if payload.clear_session_cookie == Some(true) {
        let _ = std::fs::remove_file("sessions/instagram_session.json");
        crate::api::dev_logs::push_dev_log("I", "Session", "Instagram session cookie cleared");
    } else if let Some(cookie) = payload.session_cookie {
        if !cookie.trim().is_empty() {
            let _ = std::fs::create_dir_all("sessions");
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                let _ = std::fs::set_permissions("sessions", std::fs::Permissions::from_mode(0o700));
            }
            let _ = std::fs::write("sessions/instagram_session.json", cookie.trim());
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                let _ = std::fs::set_permissions(
                    "sessions/instagram_session.json",
                    std::fs::Permissions::from_mode(0o600),
                );
            }
            crate::api::dev_logs::push_dev_log("I", "Session", "Instagram session cookie updated");
        }
    }
    if let Some(mode) = payload.pool_mode {
        let normalized = match mode.to_uppercase().as_str() {
            "FIXED_COUNT" | "PERCENTAGE" | "AUTO_ADAPTIVE" => mode.to_uppercase(),
            _ => "OFF".to_string(),
        };
        let _ = state.db.set_setting("pool_mode", &normalized);
        crate::api::dev_logs::push_dev_log("I", "PoolPolicy", &format!("Global pool_mode updated to {}", normalized));
    }
    if let Some(v) = payload.pool_fixed_threshold {
        let _ = state.db.set_setting("pool_fixed_threshold", &v.clamp(1, 1_000_000).to_string());
    }
    if let Some(v) = payload.pool_percent_threshold {
        let _ = state.db.set_setting("pool_percent_threshold", &v.clamp(0.01, 100.0).to_string());
    }
    if let Some(v) = payload.pool_digest_minutes {
        let _ = state.db.set_setting("pool_digest_minutes", &v.max(0).to_string());
    }
    if let Some(v) = payload.pool_cooldown_minutes {
        let _ = state.db.set_setting("pool_cooldown_minutes", &v.max(0).to_string());
    }
    if let Some(v) = payload.pool_anti_flicker {
        let _ = state.db.set_setting("pool_anti_flicker", &v.to_string());
    }
    if let Some(v) = payload.pool_spike_alert {
        let _ = state.db.set_setting("pool_spike_alert", &v.to_string());
    }
    if let Some(v) = payload.pool_apply_following {
        let _ = state.db.set_setting("pool_apply_following", &v.to_string());
    }
    if let Some(v) = payload.pool_suppress_logs {
        let _ = state.db.set_setting("pool_suppress_logs", &v.to_string());
    }
    if let Some(v) = payload.list_completeness_guard {
        let _ = state.db.set_setting("list_completeness_guard", &v.to_string());
    }
    if let Some(preset) = payload.archiver_speed_preset {
        let norm = match preset.to_uppercase().as_str() {
            "ECO" | "FAST" | "TURBO" => preset.to_uppercase(),
            _ => "BALANCED".to_string(),
        };
        let _ = state.db.set_setting("archiver_speed_preset", &norm);
    }
    if let Some(w) = payload.download_workers {
        let _ = state.db.set_setting("download_workers", &w.clamp(1, 10).to_string());
    }
    if let Some(lim) = payload.max_posts_sync_limit {
        let _ = state.db.set_setting("max_posts_sync_limit", &lim.clamp(0, 5_000).to_string());
    }
    if let Some(v) = payload.yt_dlp_enabled {
        let _ = state.db.set_setting("yt_dlp_enabled", &v.to_string());
    }
    if let Some(q) = payload.yt_dlp_quality {
        let norm = match q.to_uppercase().as_str() {
            "HD_1080" | "HD_720" | "DATA_SAVER" => q.to_uppercase(),
            _ => "BEST".to_string(),
        };
        let _ = state.db.set_setting("yt_dlp_quality", &norm);
    }
    if let Some(v) = payload.auto_download_media {
        let _ = state.db.set_setting("auto_download_media", &v.to_string());
    }
    if let Some(v) = payload.reposts_enabled {
        let _ = state.db.set_setting("reposts_enabled", &v.to_string());
    }
    if let Some(v) = payload.reposts_reuse_archives {
        let _ = state.db.set_setting("reposts_reuse_archives", &v.to_string());
    }
    if let Some(v) = payload.reposts_cache_on_open {
        let _ = state.db.set_setting("reposts_cache_on_open", &v.to_string());
    }
    if let Some(v) = payload.reposts_cache_max_mb {
        let _ = state.db.set_setting("reposts_cache_max_mb", &v.clamp(50, 2048).to_string());
        crate::api::reposts::enforce_repost_cache_limits(&state);
    }
    if let Some(v) = payload.reposts_cache_retention_days {
        let _ = state.db.set_setting("reposts_cache_retention_days", &v.clamp(1, 365).to_string());
        crate::api::reposts::enforce_repost_cache_limits(&state);
    }
    if let Some(v) = payload.reposts_notify_new {
        let _ = state.db.set_setting("reposts_notify_new", &v.to_string());
    }
    if let Some(v) = payload.reposts_notify_vanished {
        let _ = state.db.set_setting("reposts_notify_vanished", &v.to_string());
    }
    if payload.log_max_entries.is_some() || payload.log_min_level.is_some() {
        let max_opt = payload.log_max_entries.map(|v| v.max(0) as usize);
        crate::api::dev_logs::configure(max_opt, payload.log_min_level.as_deref());
        let _ = state.db.set_setting(
            "log_max_entries",
            &crate::api::dev_logs::current_max_entries().to_string(),
        );
        let _ = state.db.set_setting("log_min_level", crate::api::dev_logs::current_min_level());
    }
    if let Some(v) = payload.comment_archive_concurrency {
        let _ = state.db.set_setting("comment_archive_concurrency", &v.clamp(1, 6).to_string());
    }
    if let Some(v) = payload.comment_archive_max_per_post {
        let safe = if v <= 0 { 0 } else { v.clamp(1, 50_000) };
        let _ = state.db.set_setting("comment_archive_max_per_post", &safe.to_string());
    }
    state.scheduler.downloads.notify_settings_changed();

    (StatusCode::OK, Json(json!({ "status": "ok" })))
}

pub async fn export_session_cookie() -> impl IntoResponse {
    match std::fs::read_to_string("sessions/instagram_session.json") {
        Ok(content) if !content.trim().is_empty() => (
            StatusCode::OK,
            Json(json!({
                "status": "ok",
                "cookie": content.trim()
            })),
        ),
        _ => (
            StatusCode::OK,
            Json(json!({
                "status": "ok",
                "cookie": ""
            })),
        ),
    }
}

fn is_valid_session_id_value(raw: &str) -> bool {
    let v = raw.trim().trim_matches('"').trim_matches('\'');
    if v.len() < 8 {
        return false;
    }
    !matches!(
        v.to_ascii_lowercase().as_str(),
        "deleted" | "null" | "none" | "undefined"
    )
}

pub fn has_valid_session_cookie_file(path: &str) -> bool {
    let Ok(raw) = std::fs::read_to_string(path) else {
        return false;
    };
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return false;
    }
    if let Ok(val) = serde_json::from_str::<serde_json::Value>(trimmed) {
        if let Some(obj) = val.as_object() {
            if let Some(sid) = obj.get("sessionid").and_then(|v| v.as_str()) {
                return is_valid_session_id_value(sid);
            }
            if let Some(cookies_arr) = obj.get("cookies").and_then(|v| v.as_array()) {
                for item in cookies_arr {
                    if item.get("name").and_then(|v| v.as_str()) == Some("sessionid") {
                        if let Some(sv) = item.get("value").and_then(|v| v.as_str()) {
                            return is_valid_session_id_value(sv);
                        }
                    }
                }
            }
        }
        if let Some(arr) = val.as_array() {
            for item in arr {
                if item.get("name").and_then(|v| v.as_str()) == Some("sessionid") {
                    if let Some(sv) = item.get("value").and_then(|v| v.as_str()) {
                        return is_valid_session_id_value(sv);
                    }
                }
            }
        }
    }
    for part in trimmed.split(';') {
        if let Some((k, v)) = part.split_once('=') {
            if k.trim().eq_ignore_ascii_case("sessionid") {
                return is_valid_session_id_value(v);
            }
        }
    }
    false
}
