pub mod auth;
pub mod backup;
pub mod comments;
pub mod dev_logs;
pub mod downloads;
pub mod gateway;
pub mod media;
pub mod network;
pub mod notifications;
pub mod reposts;
pub mod settings;
pub mod storage;
pub mod system;
pub mod targets;
pub mod ws;

use axum::{
    http::{header, HeaderValue, Method, StatusCode},
    response::IntoResponse,
    routing::{get, post},
    Json, Router,
};
use serde_json::json;
use std::sync::Arc;
use tower_http::cors::CorsLayer;
use tower_http::services::ServeDir;

use crate::db::Database;
use crate::network::NetworkShieldService;
use crate::scheduler::Scheduler;

pub struct AppState {
    pub db: Database,
    pub scheduler: Arc<Scheduler>,
    pub network_shield: Arc<NetworkShieldService>,
    pub sessions: std::sync::Mutex<auth::Sessions>,
}

pub async fn health_check() -> impl IntoResponse {
    (
        StatusCode::OK,
        Json(json!({
            "status": "ok",
            "app": "instalogger",
            "version": env!("CARGO_PKG_VERSION")
        })),
    )
}

pub fn create_router(db: Database, scheduler: Arc<Scheduler>) -> Router {
    let network_shield = NetworkShieldService::new(db.clone());
    create_router_with_shield(db, scheduler, network_shield)
}

pub fn create_router_with_shield(
    db: Database,
    scheduler: Arc<Scheduler>,
    network_shield: Arc<NetworkShieldService>,
) -> Router {
    dev_logs::register_event_bus(scheduler.events_tx.clone());
    let state = Arc::new(AppState {
        db,
        scheduler,
        network_shield,
        sessions: Default::default(),
    });

    let api_routes = Router::new()
        .route("/system/update-check", get(system::check_updates))
        .route("/targets", get(targets::list_targets).post(targets::add_target))
        .route(
            "/targets/{id}",
            get(targets::get_target).delete(targets::delete_target),
        )
        .route("/targets/{id}/about", get(targets::get_target_about))
        .route("/targets/{id}/turbo", post(targets::toggle_turbo))
        .route("/targets/{id}/status", post(targets::set_target_status))
        .route("/targets/{id}/interval", post(targets::set_target_interval))
        .route("/targets/{id}/policies", post(targets::set_target_policies))
        .route("/targets/{id}/history", get(targets::get_target_history))
        .route("/targets/{id}/activity-heatmap", get(targets::get_target_activity_heatmap))
        .route("/targets/{id}/check-now", post(targets::check_target_now))
        .route("/targets/{id}/sync-media", post(targets::sync_target_media))
        .route(
            "/targets/{id}/pool",
            get(targets::get_target_pool).post(targets::update_target_pool),
        )
        .route("/targets/{id}/pool/flush", post(targets::flush_target_pool))
        .route("/targets/{id}/logs", get(targets::get_target_logs))
        .route("/targets/{id}/avatars", get(targets::get_target_avatars))
        .route("/targets/{id}/avatars/{filename}", axum::routing::delete(targets::delete_target_avatar))
        .route("/targets/{id}/relationships", get(targets::get_target_relationships))
        .route("/targets/{id}/sync-relationships", post(targets::sync_target_relationships))
        .route("/targets/{id}/media", get(media::list_media))
        .route("/targets/{id}/media/{media_id}", axum::routing::delete(targets::delete_target_media_item))
        .route("/targets/{id}/media/{media_id}/assets", get(targets::get_media_assets))
        .route(
            "/targets/{id}/media/{media_id}/assets/{position}/file",
            get(targets::serve_media_asset_file),
        )
        .route("/targets/{id}/comments", get(comments::list_target_comments))
        .route("/targets/{id}/posts/{shortcode}/comments", get(comments::list_post_comments))
        .route("/targets/{id}/posts/{shortcode}/comments/sync", post(comments::sync_post_comments))
        .route("/targets/{id}/posts/{shortcode}/comments/export", get(comments::export_post_comments))
        .route("/targets/{id}/comments/archive-all", post(comments::archive_all_target_comments))
        .route("/targets/{id}/comments/archive-status", get(comments::get_comment_archive_status))
        .route("/targets/{id}/comments/archive-cancel", post(comments::cancel_comment_archive))
        .route(
            "/comment-trackers",
            get(comments::list_comment_trackers).post(comments::add_comment_tracker),
        )
        .route("/comment-trackers/{id}", axum::routing::delete(comments::delete_comment_tracker))
        .route("/comment-trackers/{id}/toggle", post(comments::toggle_comment_tracker))
        .route("/comment-media/{dedup_key}", get(comments::serve_comment_media))
        .route("/comment-media/{dedup_key}/download", get(comments::download_comment_media))
        .route("/targets/{id}/reposts", get(reposts::list_target_reposts))
        .route("/targets/{id}/reposts/sync", post(reposts::sync_target_reposts_now))
        .route("/targets/{id}/reposts/{repost_id}/open", post(reposts::open_repost))
        .route("/reposts/cache", get(reposts::get_repost_cache_stats))
        .route("/reposts/cache/clear", post(reposts::clear_repost_cache))
        .route(
            "/notifications",
            get(notifications::list_notifications).delete(notifications::clear_notifications),
        )
        .route("/notifications/read-all", post(notifications::mark_all_read))
        .route("/notifications/{id}/read", post(notifications::mark_one_read))
        .route("/notifications/{id}", axum::routing::delete(notifications::delete_one_notification))
        .route(
            "/notification-rules",
            get(notifications::list_notification_rules).post(notifications::upsert_notification_rule),
        )
        .route("/storage", get(storage::get_storage_overview))
        .route("/storage/cleanup", post(storage::cleanup_storage))
        .route("/storage/export/{target_id}", get(storage::export_target_archive_zip))
        .route("/providers/health", get(storage::list_provider_health))
        .route("/providers/health/reset", post(storage::reset_provider_health))
        .route("/auth/setup", post(auth::setup_pin))
        .route("/auth/disable", post(auth::disable_pin))
        .route("/auth/timeout", post(auth::update_lock_timeout))
        .route("/auth/lock", post(auth::lock_dashboard))
        .route("/downloads", get(downloads::list_downloads))
        .route("/downloads/pause-all", post(downloads::pause_all_downloads))
        .route("/downloads/resume-all", post(downloads::resume_all_downloads))
        .route("/downloads/clear-completed", post(downloads::clear_completed_downloads))
        .route("/downloads/{id}/pause", post(downloads::pause_download))
        .route("/downloads/{id}/resume", post(downloads::resume_download))
        .route("/downloads/{id}/cancel", post(downloads::cancel_download))
        .route("/downloads/{id}/retry", post(downloads::retry_download))
        .route(
            "/settings",
            get(settings::get_settings).post(settings::update_settings),
        )
        .route("/settings/session-export", get(settings::export_session_cookie))
        .route(
            "/gateway",
            get(gateway::get_gateway).post(gateway::update_gateway),
        )
        .route("/gateway/test", post(gateway::test_gateway))
        .route("/gateway/sync-quotas", post(gateway::sync_gateway_quotas))
        .route("/network/status", get(network::get_status))
        .route(
            "/network/config",
            axum::routing::put(network::update_config)
                .post(network::update_config)
                .patch(network::update_config),
        )
        .route("/network/rotate", post(network::rotate_ip))
        .route("/network/test", post(network::test_route))
        .route(
            "/network/proxies",
            get(network::list_proxies).post(network::add_proxies),
        )
        .route("/network/proxies/{id}/toggle", post(network::toggle_proxy))
        .route("/network/proxies/{id}/select", post(network::select_proxy))
        .route("/network/proxies/{id}/test", post(network::test_proxy))
        .route(
            "/network/proxies/{id}",
            axum::routing::delete(network::delete_proxy),
        )
        .route("/network/tor/start", post(network::start_tor))
        .route("/network/tor/stop", post(network::stop_tor))
        .route("/backup/export", get(backup::export_backup))
        .route("/backup/import", post(backup::import_backup))
        .route(
            "/dev-logs",
            get(dev_logs::get_dev_logs).delete(dev_logs::clear_dev_logs),
        )
        .route("/dev-logs/config", post(dev_logs::update_dev_logs_config))
        .route("/dev-logs/export", get(dev_logs::export_dev_logs))
        .route("/ws", get(ws::ws_handler))
        .fallback(api_not_found);

    let cors = CorsLayer::new()
        .allow_origin([
            HeaderValue::from_static("http://localhost:3000"),
            HeaderValue::from_static("http://127.0.0.1:3000"),
            HeaderValue::from_static("http://[::1]:3000"),
            HeaderValue::from_static("http://localhost:5173"),
            HeaderValue::from_static("http://127.0.0.1:5173"),
        ])
        .allow_methods([
            Method::GET,
            Method::POST,
            Method::PUT,
            Method::PATCH,
            Method::DELETE,
            Method::OPTIONS,
        ])
        .allow_headers([
            header::CONTENT_TYPE,
            header::AUTHORIZATION,
            header::ACCEPT,
            header::HeaderName::from_static("x-auth-token"),
        ]);

    let archives_dir = crate::vault::archives_root();
    crate::vault::ensure_private_dir(&archives_dir);

    match resolve_web_dist_dir() {
        Some(dir) => tracing::info!("Web Dashboard bundle found at {:?}", dir),
        None => {
            tracing::warn!(
                "Web Dashboard bundle (web/dist/index.html) not found. Run `instalogger build --web` to build the web console."
            );
            dev_logs::push_dev_log(
                "W",
                "Web",
                "Web Dashboard bundle (web/dist/index.html) missing. Run `instalogger build --web`.",
            );
        }
    }

    Router::new()
        .nest("/api", api_routes)
        .nest_service("/archives", ServeDir::new(archives_dir))
        .layer(axum::middleware::from_fn_with_state(state.clone(), auth::require_session))
        .route("/api/health", get(health_check))
        .route("/api/auth/status", get(auth::get_auth_status))
        .route("/api/auth/unlock", post(auth::unlock_pin))
        .fallback(serve_web_dashboard)
        .layer(cors)
        .with_state(state)
}

fn has_web_index(dir: &std::path::Path) -> bool {
    dir.join("index.html").is_file()
}

pub fn resolve_web_dist_dir() -> Option<std::path::PathBuf> {
    if let Ok(explicit) = std::env::var("INSTALOGGER_WEB_DIR") {
        let trimmed = explicit.trim();
        if !trimmed.is_empty() {
            let p = std::path::PathBuf::from(trimmed);
            if has_web_index(&p) {
                return Some(p);
            }
        }
    }

    let rel = std::path::PathBuf::from("web").join("dist");
    if has_web_index(&rel) {
        return Some(rel);
    }

    if let Ok(home_proj) = std::env::var("INSTALOGGER_HOME") {
        let trimmed = home_proj.trim();
        if !trimmed.is_empty() {
            let p = std::path::PathBuf::from(trimmed).join("web").join("dist");
            if has_web_index(&p) {
                return Some(p);
            }
        }
    }

    if let Ok(home) = std::env::var("HOME") {
        let trimmed = home.trim();
        if !trimmed.is_empty() {
            let p = std::path::PathBuf::from(trimmed)
                .join(".instalogger")
                .join("web")
                .join("dist");
            if has_web_index(&p) {
                return Some(p);
            }
        }
    }

    let android_default = std::path::PathBuf::from("/storage/emulated/0/instalogger/web/dist");
    if has_web_index(&android_default) {
        return Some(android_default);
    }

    if let Ok(exe) = std::env::current_exe() {
        let mut cur = exe.parent();
        for _ in 0..4 {
            let Some(dir) = cur else { break };
            let cand = dir.join("web").join("dist");
            if has_web_index(&cand) {
                return Some(cand);
            }
            cur = dir.parent();
        }
    }

    None
}

fn content_type_for_path(path: &std::path::Path) -> &'static str {
    match path
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.to_ascii_lowercase())
        .as_deref()
    {
        Some("html") | Some("htm") => "text/html; charset=utf-8",
        Some("js") | Some("mjs") => "application/javascript; charset=utf-8",
        Some("css") => "text/css; charset=utf-8",
        Some("svg") => "image/svg+xml",
        Some("png") => "image/png",
        Some("jpg") | Some("jpeg") => "image/jpeg",
        Some("webp") => "image/webp",
        Some("gif") => "image/gif",
        Some("ico") => "image/x-icon",
        Some("json") | Some("map") => "application/json; charset=utf-8",
        Some("woff2") => "font/woff2",
        Some("woff") => "font/woff",
        Some("ttf") => "font/ttf",
        Some("wasm") => "application/wasm",
        Some("txt") => "text/plain; charset=utf-8",
        _ => "application/octet-stream",
    }
}

fn is_static_asset_request(rel: &str) -> bool {
    if rel.starts_with("assets/") {
        return true;
    }
    matches!(
        std::path::Path::new(rel)
            .extension()
            .and_then(|e| e.to_str())
            .map(|s| s.to_ascii_lowercase())
            .as_deref(),
        Some(
            "js" | "mjs"
                | "css"
                | "svg"
                | "png"
                | "jpg"
                | "jpeg"
                | "webp"
                | "gif"
                | "ico"
                | "json"
                | "map"
                | "woff"
                | "woff2"
                | "ttf"
                | "wasm"
        )
    )
}

async fn serve_web_dashboard(
    req: axum::http::Request<axum::body::Body>,
) -> axum::response::Response {
    let method = req.method().clone();
    if method != Method::GET && method != Method::HEAD {
        return StatusCode::METHOD_NOT_ALLOWED.into_response();
    }

    let Some(web_dir) = resolve_web_dist_dir() else {
        return missing_web_bundle_response(method == Method::HEAD);
    };

    let raw_path = req.uri().path().trim_start_matches('/');
    let mut clean_rel = std::path::PathBuf::new();
    for comp in std::path::Path::new(raw_path).components() {
        match comp {
            std::path::Component::Normal(part) => clean_rel.push(part),
            std::path::Component::CurDir => {}
            std::path::Component::ParentDir
            | std::path::Component::RootDir
            | std::path::Component::Prefix(_) => {
                return StatusCode::BAD_REQUEST.into_response();
            }
        }
    }

    let rel_str = clean_rel.to_string_lossy().replace('\\', "/");
    let candidate = if rel_str.is_empty() {
        web_dir.join("index.html")
    } else {
        web_dir.join(&clean_rel)
    };

    let (target_file, is_immutable_asset) = if candidate.is_file() {
        (candidate, rel_str.starts_with("assets/"))
    } else if is_static_asset_request(&rel_str) {
        return StatusCode::NOT_FOUND.into_response();
    } else {
        (web_dir.join("index.html"), false)
    };

    let bytes = match tokio::fs::read(&target_file).await {
        Ok(b) => b,
        Err(_) => return missing_web_bundle_response(method == Method::HEAD),
    };

    let mime = content_type_for_path(&target_file);
    let cache_control = if is_immutable_asset {
        "public, max-age=31536000, immutable"
    } else {
        "no-cache"
    };

    let body = if method == Method::HEAD {
        axum::body::Body::empty()
    } else {
        axum::body::Body::from(bytes)
    };

    axum::http::Response::builder()
        .status(StatusCode::OK)
        .header(header::CONTENT_TYPE, mime)
        .header(header::CACHE_CONTROL, cache_control)
        .body(body)
        .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response())
}

fn missing_web_bundle_response(head_only: bool) -> axum::response::Response {
    let html = r#"<!doctype html>
<html lang="az">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>InstaLogger — Web Console Setup</title>
  <style>
    :root { color-scheme: light dark; }
    body { margin: 0; font-family: system-ui, sans-serif; background: #141415; color: #ededed; min-height: 100vh; display: flex; align-items: center; justify-content: center; padding: 20px; box-sizing: border-box; }
    .card { max-width: 520px; width: 100%; background: #1c1d21; border: 1px solid rgba(255,255,255,0.1); border-radius: 20px; padding: 24px; box-shadow: 0 18px 40px rgba(0,0,0,0.4); }
    h1 { margin: 0 0 8px; font-size: 19px; font-weight: 600; }
    p { margin: 0 0 14px; font-size: 13.5px; line-height: 1.55; color: #a1a1a6; }
    pre { margin: 0 0 16px; background: #101114; border: 1px solid rgba(255,255,255,0.08); border-radius: 12px; padding: 12px 14px; font-size: 12.5px; overflow-x: auto; color: #58a6ff; }
    button { background: #0c7ff2; color: #fff; border: 0; border-radius: 12px; padding: 10px 16px; font-size: 13px; font-weight: 600; cursor: pointer; }
  </style>
</head>
<body>
  <div class="card">
    <h1>Web panel hələ qurulmayıb</h1>
    <p>InstaLogger API işləyir, lakin <code>web/dist</code> faylları tapılmadı. Termux və ya terminalda aşağıdakı əmri icra edin, sonra səhifəni yeniləyin:</p>
    <pre>pkg install nodejs -y
instalogger build --web</pre>
    <button onclick="location.reload()">Yenidən yoxla</button>
  </div>
</body>
</html>"#;

    let body = if head_only {
        axum::body::Body::empty()
    } else {
        axum::body::Body::from(html)
    };

    axum::http::Response::builder()
        .status(StatusCode::SERVICE_UNAVAILABLE)
        .header(header::CONTENT_TYPE, "text/html; charset=utf-8")
        .header(header::CACHE_CONTROL, "no-store")
        .body(body)
        .unwrap_or_else(|_| StatusCode::SERVICE_UNAVAILABLE.into_response())
}

async fn api_not_found(req: axum::http::Request<axum::body::Body>) -> impl axum::response::IntoResponse {
    let method = req.method().to_string();
    let path = req.uri().path().to_string();
    crate::api::dev_logs::push_dev_log(
        "W",
        "API",
        &format!("Unhandled API route: {} {}", method, path),
    );
    (
        axum::http::StatusCode::NOT_FOUND,
        axum::Json(serde_json::json!({
            "status": "error",
            "error": format!("API endpoint not found: {} {}", method, path)
        })),
    )
}
