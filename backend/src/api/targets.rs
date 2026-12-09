use axum::{
    extract::{Path, State},
    http::{header, StatusCode},
    response::IntoResponse,
    Json,
};
use chrono::Utc;
use serde::Deserialize;
use serde_json::json;
use std::sync::Arc;
use tracing::{error, info};

use crate::api::AppState;
use crate::models::Target;

#[derive(Deserialize)]
pub struct AddTargetPayload {
    pub username: String,
    pub turbo: Option<bool>,
}

#[derive(Deserialize)]
pub struct ToggleTurboPayload {
    pub turbo: bool,
}

#[derive(Deserialize)]
pub struct SetStatusPayload {
    pub status: String, // active | paused
}

#[derive(Deserialize)]
pub struct SetIntervalPayload {
    pub check_interval_seconds: i64,
}

#[derive(Deserialize)]
pub struct SetPoliciesPayload {
    pub session_policy: Option<String>,     // auto | use_session | no_session
    pub api_gateway_policy: Option<String>, // global | fallback | priority | off
}

#[derive(Deserialize)]
pub struct HistoryQuery {
    pub range: Option<String>, // 24h | 7d | 30d | all
}

#[derive(Deserialize)]
pub struct AboutQuery {
    pub refresh: Option<String>,
}

#[derive(Deserialize)]
pub struct ActivityHeatmapQuery {
    pub range: Option<String>,
    pub category: Option<String>,
    pub tz_offset: Option<i32>,
}

pub fn resolve_target_session_file(target: &Target) -> Option<String> {
    if target.session_policy.eq_ignore_ascii_case("no_session") {
        return None;
    }
    let session_file = format!("sessions/session_{}.json", target.username);
    if std::path::Path::new(&session_file).exists() {
        Some(session_file)
    } else if std::path::Path::new("sessions/instagram_session.json").exists() {
        Some("sessions/instagram_session.json".to_string())
    } else {
        None
    }
}

pub async fn list_targets(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    match state.db.list_targets() {
        Ok(targets) => (StatusCode::OK, Json(json!({ "status": "ok", "targets": targets }))),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn get_target(
    State(state): State<Arc<AppState>>,
    Path(id_or_username): Path<String>,
) -> impl IntoResponse {
    match state.db.get_target(&id_or_username) {
        Ok(Some(target)) => (StatusCode::OK, Json(json!({ "status": "ok", "target": target }))),
        Ok(None) => (
            StatusCode::NOT_FOUND,
            Json(json!({ "status": "not_found", "message": "Target not found" })),
        ),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn get_target_about(
    State(state): State<Arc<AppState>>,
    Path(id_or_username): Path<String>,
    axum::extract::Query(query): axum::extract::Query<AboutQuery>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id_or_username) {
        Ok(Some(t)) => t,
        Ok(None) => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "not_found", "message": "Target not found" })),
            )
        }
        Err(e) => {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(json!({ "status": "error", "message": e.to_string() })),
            )
        }
    };

    let force_refresh = matches!(
        query.refresh.as_deref().map(|s| s.trim().to_ascii_lowercase()).as_deref(),
        Some("1") | Some("true") | Some("yes")
    );
    let now_ms = Utc::now().timestamp_millis();
    let ttl_ms = 24 * 60 * 60 * 1000_i64;
    let has_cached = target.account_joined_date.is_some() || target.account_country.is_some();
    let is_fresh = target.account_about_checked_at > 0 && (now_ms - target.account_about_checked_at) < ttl_ms;

    if !force_refresh && is_fresh && has_cached {
        return (
            StatusCode::OK,
            Json(json!({
                "status": "ok",
                "target_id": target.id,
                "username": target.username,
                "joined_date": target.account_joined_date,
                "country": target.account_country,
                "is_verified": target.is_verified,
                "requires_session": false,
                "checked_at": target.account_about_checked_at,
                "cached": true
            })),
        );
    }

    let session_path = resolve_target_session_file(&target);
    match state
        .scheduler
        .worker
        .fetch_account_about(
            &target.username,
            Some(&target.id),
            session_path.as_deref(),
            Some(&target.api_gateway_policy),
        )
        .await
    {
        Ok(res) => {
            let joined = res.joined_date.or(target.account_joined_date.clone());
            let country = res.country.or(target.account_country.clone());
            let verified = res.is_verified || target.is_verified;
            let _ = state.db.update_target_account_about(
                &target.id,
                joined.as_deref(),
                country.as_deref(),
                verified,
                now_ms,
            );
            (
                StatusCode::OK,
                Json(json!({
                    "status": "ok",
                    "target_id": target.id,
                    "username": target.username,
                    "joined_date": joined,
                    "country": country,
                    "is_verified": verified,
                    "requires_session": res.requires_session,
                    "checked_at": now_ms,
                    "cached": false
                })),
            )
        }
        Err(_) => (
            StatusCode::OK,
            Json(json!({
                "status": "ok",
                "target_id": target.id,
                "username": target.username,
                "joined_date": target.account_joined_date,
                "country": target.account_country,
                "is_verified": target.is_verified,
                "requires_session": session_path.is_none(),
                "checked_at": target.account_about_checked_at,
                "cached": true
            })),
        ),
    }
}

pub async fn add_target(
    State(state): State<Arc<AppState>>,
    Json(payload): Json<AddTargetPayload>,
) -> impl IntoResponse {
    let clean_username = payload.username.trim().trim_start_matches('@').to_string();

    if clean_username.is_empty()
        || clean_username.len() > 30
        || !clean_username.chars().all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '.')
        || clean_username.contains("..")
    {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({
                "status": "error",
                "message": "Invalid username. Must be 1-30 characters containing only letters, numbers, underscores, or periods."
            })),
        );
    }

    if let Ok(Some(existing)) = state.db.get_target(&clean_username) {
        return (
            StatusCode::CONFLICT,
            Json(json!({
                "status": "error",
                "message": format!("Target @{} is already being monitored", existing.username),
                "target": existing
            })),
        );
    }

    info!("Adding new target: @{}", clean_username);

    // Resolve profile
    let session_file = format!("sessions/session_{}.json", clean_username);
    let session_path = if std::path::Path::new(&session_file).exists() {
        Some(session_file.as_str())
    } else if std::path::Path::new("sessions/instagram_session.json").exists() {
        Some("sessions/instagram_session.json")
    } else {
        None
    };

    let mut initial_warning: Option<String> = None;
    let snapshot = match state
        .scheduler
        .worker
        .check_profile(&clean_username, session_path, Some("global"))
        .await
    {
        Ok(s) => {
            crate::api::dev_logs::push_dev_log(
                "I",
                "Targets",
                &format!(
                    "Added @{} (followers={}, following={}, posts={})",
                    clean_username, s.followers_count, s.following_count, s.media_count
                ),
            );
            s
        }
        Err(e) => {
            error!("Initial profile fetch failed for @{}: {}", clean_username, e);
            crate::api::dev_logs::push_dev_log(
                "W",
                "Targets",
                &format!("Initial fetch failed for @{}: {}", clean_username, e),
            );
            initial_warning = Some(e.to_string());
            crate::scheduler::ProfileSnapshot {
                id: format!("usr_{}", clean_username),
                username: clean_username.clone(),
                full_name: "".to_string(),
                biography: "".to_string(),
                is_private: false,
                followed_by_viewer: false,
                media_count: 0,
                followers_count: 0,
                following_count: 0,
                latest_story_at: 0,
                profile_pic_url: "".to_string(),
                profile_pic_path: None,
                avatar_hash: None,
                profile_hash: None,
            }
        }
    };

    let target = Target {
        id: snapshot.id.clone(),
        username: snapshot.username.clone(),
        full_name: snapshot.full_name.clone(),
        biography: snapshot.biography.clone(),
        is_private: snapshot.is_private,
        followed_by_viewer: snapshot.followed_by_viewer,
        media_count: snapshot.media_count,
        followers_count: snapshot.followers_count,
        following_count: snapshot.following_count,
        latest_story_at: snapshot.latest_story_at,
        profile_pic_path: snapshot.profile_pic_path.clone(),
        avatar_hash: snapshot.avatar_hash.clone(),
        profile_hash: snapshot.profile_hash.clone(),
        status: "active".to_string(),
        turbo_mode: payload.turbo.unwrap_or(false),
        check_interval_seconds: 300,
        session_policy: "auto".to_string(),
        api_gateway_policy: "global".to_string(),
        last_checked_at: Some(Utc::now()),
        last_status_change_at: None,
        created_at: Utc::now(),
        account_joined_date: None,
        account_country: None,
        is_verified: false,
        account_about_checked_at: 0,
    };

    if let Ok(Some(existing)) = state.db.get_target(&target.id) {
        return (
            StatusCode::CONFLICT,
            Json(json!({
                "status": "error",
                "message": format!("Target @{} is already being monitored", existing.username),
                "target": existing
            })),
        );
    }

    if let Err(e) = state.db.create_target(&target) {
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        );
    }

    // If initial fetch succeeded and account is public or authorized follower, trigger archival with session
    if initial_warning.is_none() && (!snapshot.is_private || snapshot.followed_by_viewer) {
        let scheduler_clone = Arc::clone(&state.scheduler);
        let u_clone = snapshot.username.clone();
        let id_clone = snapshot.id.clone();
        let sess_owned = session_path.map(|s| s.to_string());
        tokio::spawn(async move {
            let _ = scheduler_clone
                .trigger_full_archive(&u_clone, &id_clone, sess_owned.as_deref(), Some("global"))
                .await;
        });
    }

    (
        StatusCode::CREATED,
        Json(json!({ "status": "ok", "target": target, "warning": initial_warning })),
    )
}

pub async fn delete_target(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    let existing = state.db.get_target(&id).ok().flatten();
    state.scheduler.downloads.cancel_for_target(&id);
    let mut keys_to_clean = vec![id.clone()];
    if let Some(ref t) = existing {
        state.scheduler.downloads.cancel_for_target(&t.id);
        state.scheduler.downloads.cancel_for_target(&t.username);
        keys_to_clean.push(t.id.clone());
        keys_to_clean.push(t.username.clone());
    }
    for k in keys_to_clean {
        for prefix in [
            "target_pool:",
            "target_pool_state:",
            "last_story_hl_sync:",
            "last_reposts_sync:",
        ] {
            let _ = state.db.delete_setting(&format!("{}{}", prefix, k));
        }
    }
    match state.db.delete_target(&id) {
        Ok(_) => (StatusCode::OK, Json(json!({ "status": "ok" }))),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn toggle_turbo(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(payload): Json<ToggleTurboPayload>,
) -> impl IntoResponse {
    match state.db.set_turbo_mode(&id, payload.turbo) {
        Ok(_) => (StatusCode::OK, Json(json!({ "status": "ok", "turbo": payload.turbo }))),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn set_target_status(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(payload): Json<SetStatusPayload>,
) -> impl IntoResponse {
    let norm = if payload.status.eq_ignore_ascii_case("paused") {
        "paused"
    } else {
        "active"
    };
    match state.db.set_target_status(&id, norm) {
        Ok(_) => (StatusCode::OK, Json(json!({ "status": "ok", "target_status": norm }))),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn set_target_interval(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(payload): Json<SetIntervalPayload>,
) -> impl IntoResponse {
    let clamped = payload.check_interval_seconds.clamp(30, 86400);
    match state.db.set_target_interval(&id, clamped) {
        Ok(_) => (
            StatusCode::OK,
            Json(json!({ "status": "ok", "check_interval_seconds": clamped })),
        ),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn set_target_policies(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(payload): Json<SetPoliciesPayload>,
) -> impl IntoResponse {
    let norm_sess = payload.session_policy.as_deref().map(|v| {
        match v.trim().to_lowercase().as_str() {
            "use_session" => "use_session",
            "no_session" => "no_session",
            _ => "auto",
        }
    });
    let norm_gw = payload.api_gateway_policy.as_deref().map(|v| {
        match v.trim().to_lowercase().as_str() {
            "fallback" => "fallback",
            "priority" => "priority",
            "off" => "off",
            _ => "global",
        }
    });
    match state.db.set_target_policies(&id, norm_sess, norm_gw) {
        Ok(_) => {
            crate::api::dev_logs::push_dev_log(
                "I",
                "Targets",
                &format!(
                    "Updated policies for {} (session={:?}, api={:?})",
                    id, norm_sess, norm_gw
                ),
            );
            let updated = state.db.get_target(&id).ok().flatten();
            (
                StatusCode::OK,
                Json(json!({
                    "status": "ok",
                    "session_policy": norm_sess,
                    "api_gateway_policy": norm_gw,
                    "target": updated
                })),
            )
        }
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn get_target_history(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    axum::extract::Query(query): axum::extract::Query<HistoryQuery>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        Ok(None) => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "not_found", "message": "Target not found" })),
            )
        }
        Err(e) => {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(json!({ "status": "error", "message": e.to_string() })),
            )
        }
    };
    let since_iso = match query.range.as_deref().unwrap_or("30d") {
        "24h" => Some((Utc::now() - chrono::Duration::hours(24)).to_rfc3339()),
        "7d" => Some((Utc::now() - chrono::Duration::days(7)).to_rfc3339()),
        "30d" => Some((Utc::now() - chrono::Duration::days(30)).to_rfc3339()),
        _ => None,
    };
    let points = state
        .db
        .list_follower_history(&target.id, since_iso.as_deref())
        .unwrap_or_default();
    (
        StatusCode::OK,
        Json(json!({ "status": "ok", "history": points })),
    )
}

pub async fn get_media_assets(
    State(state): State<Arc<AppState>>,
    Path((_target_id, media_id)): Path<(String, String)>,
) -> impl IntoResponse {
    let mut assets = state.db.list_media_assets(&media_id).unwrap_or_default();
    if let Ok(Some(parent)) = state.db.get_media(&media_id) {
        if let Some(first) = assets.iter_mut().find(|a| a.position == 0) {
            if first.relative_file_path.is_empty() && !parent.relative_file_path.is_empty() {
                if let Some(fs_path) = crate::vault::resolve_archive_path(&parent.relative_file_path) {
                    if let Ok(meta) = std::fs::metadata(&fs_path) {
                        if meta.is_file() && meta.len() > 0 {
                            first.relative_file_path = parent.relative_file_path;
                            first.file_size_bytes = meta.len() as i64;
                        }
                    }
                }
            }
        }
    }
    (
        StatusCode::OK,
        Json(json!({ "status": "ok", "assets": assets })),
    )
}

pub async fn serve_media_asset_file(
    State(state): State<Arc<AppState>>,
    Path((target_id, media_id, position)): Path<(String, String, i64)>,
) -> impl IntoResponse {
    let assets = state.db.list_media_assets(&media_id).unwrap_or_default();
    let Some(mut asset) = assets.into_iter().find(|a| a.position == position) else {
        return (
            StatusCode::NOT_FOUND,
            [(header::CONTENT_TYPE, "text/plain")],
            Vec::new(),
        )
            .into_response();
    };

    let content_type_for = |media_type: &str, path: &str| -> &'static str {
        let low = path.to_ascii_lowercase();
        if low.ends_with(".mp4") || media_type.eq_ignore_ascii_case("video") {
            "video/mp4"
        } else if low.ends_with(".png") {
            "image/png"
        } else if low.ends_with(".webp") {
            "image/webp"
        } else {
            "image/jpeg"
        }
    };

    if !asset.relative_file_path.is_empty() {
        if let Some(fs_path) = crate::vault::resolve_archive_path(&asset.relative_file_path) {
            if let Ok(bytes) = std::fs::read(&fs_path) {
                if !bytes.is_empty() {
                    let ct = content_type_for(&asset.media_type, &asset.relative_file_path);
                    return (StatusCode::OK, [(header::CONTENT_TYPE, ct)], bytes).into_response();
                }
            }
        }
    }

    if position == 0 {
        if let Ok(Some(parent)) = state.db.get_media(&media_id) {
            if let Some(fs_path) = crate::vault::resolve_archive_path(&parent.relative_file_path) {
                if let Ok(bytes) = std::fs::read(&fs_path) {
                    if !bytes.is_empty() {
                        asset.relative_file_path = parent.relative_file_path.clone();
                        asset.file_size_bytes = bytes.len() as i64;
                        let _ = state.db.upsert_media_assets(std::slice::from_ref(&asset));
                        let ct = content_type_for(&asset.media_type, &asset.relative_file_path);
                        return (StatusCode::OK, [(header::CONTENT_TYPE, ct)], bytes).into_response();
                    }
                }
            }
        }
    }

    let url = asset.cdn_url.trim();
    if !url.starts_with("https://") && !url.starts_with("http://") {
        return (
            StatusCode::NOT_FOUND,
            [(header::CONTENT_TYPE, "text/plain")],
            Vec::new(),
        )
            .into_response();
    }

    let mut builder = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(20))
        .no_proxy()
        .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
    match state.network_shield.effective_route_uri("media_downloads") {
        Ok(Some(proxy_uri)) => {
            if let Ok(px) = reqwest::Proxy::all(&proxy_uri) {
                builder = builder.proxy(px);
            } else {
                return (StatusCode::BAD_GATEWAY, [(header::CONTENT_TYPE, "text/plain")], Vec::new())
                    .into_response();
            }
        }
        Ok(None) => {}
        Err(_) => {
            return (StatusCode::SERVICE_UNAVAILABLE, [(header::CONTENT_TYPE, "text/plain")], Vec::new())
                .into_response();
        }
    }

    let Ok(client) = builder.build() else {
        return (StatusCode::INTERNAL_SERVER_ERROR, [(header::CONTENT_TYPE, "text/plain")], Vec::new())
            .into_response();
    };
    let Ok(resp) = client.get(url).send().await else {
        return (StatusCode::BAD_GATEWAY, [(header::CONTENT_TYPE, "text/plain")], Vec::new())
            .into_response();
    };
    if !resp.status().is_success() {
        return (StatusCode::NOT_FOUND, [(header::CONTENT_TYPE, "text/plain")], Vec::new())
            .into_response();
    }
    let Ok(bytes) = resp.bytes().await else {
        return (StatusCode::BAD_GATEWAY, [(header::CONTENT_TYPE, "text/plain")], Vec::new())
            .into_response();
    };
    if bytes.len() <= 128 {
        return (StatusCode::NOT_FOUND, [(header::CONTENT_TYPE, "text/plain")], Vec::new())
            .into_response();
    }

    let eff_target = if asset.target_id.is_empty() {
        target_id
    } else {
        asset.target_id.clone()
    };
    let safe_tid = crate::vault::sanitize_id(&eff_target);
    let shortcode = media_id
        .strip_prefix("post_")
        .or_else(|| media_id.strip_prefix("reel_"))
        .unwrap_or(&media_id);
    let safe_code = crate::vault::sanitize_id(shortcode);
    let ext = if asset.media_type.eq_ignore_ascii_case("video") {
        "mp4"
    } else {
        "jpg"
    };
    let posts_dir = crate::vault::target_dir(&safe_tid).join("posts");
    crate::vault::ensure_private_dir(&posts_dir);
    let fname = format!("{}_slide_{}.{}", safe_code, position, ext);
    let dest = posts_dir.join(&fname);
    if std::fs::write(&dest, &bytes).is_ok() {
        asset.relative_file_path = format!("archives/{}/posts/{}", safe_tid, fname);
        asset.file_size_bytes = bytes.len() as i64;
        let _ = state.db.upsert_media_assets(std::slice::from_ref(&asset));
    }

    let ct = content_type_for(&asset.media_type, &fname);
    (StatusCode::OK, [(header::CONTENT_TYPE, ct)], bytes.to_vec()).into_response()
}

pub async fn delete_target_media_item(
    State(state): State<Arc<AppState>>,
    Path((id, media_id)): Path<(String, String)>,
) -> impl IntoResponse {
    let _target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        _ => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "not_found", "message": "Target not found" })),
            )
        }
    };
    let mut freed_bytes: u64 = 0;
    if let Ok(Some(item)) = state.db.delete_media_item(&media_id) {
        let rel = item.relative_file_path.trim_start_matches('/');
        if let Some(p) = crate::vault::resolve_archive_path(rel) {
            if let Ok(meta) = std::fs::metadata(&p) {
                freed_bytes = freed_bytes.saturating_add(meta.len());
            }
            let _ = std::fs::remove_file(&p);
            if let Some(stem) = p.file_stem().and_then(|s| s.to_str()) {
                if let Some(parent) = p.parent() {
                    for suffix in ["_thumb.jpg", "_caption.txt", "_meta.json"] {
                        let sidecar = parent.join(format!("{}{}", stem, suffix));
                        if let Ok(meta) = std::fs::metadata(&sidecar) {
                            freed_bytes = freed_bytes.saturating_add(meta.len());
                        }
                        let _ = std::fs::remove_file(&sidecar);
                    }
                }
            }
        }
    }
    (
        StatusCode::OK,
        Json(json!({ "status": "ok", "freed_bytes": freed_bytes })),
    )
}

pub async fn delete_target_avatar(
    State(state): State<Arc<AppState>>,
    Path((id, filename)): Path<(String, String)>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        _ => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "not_found", "message": "Target not found" })),
            )
        }
    };
    if filename.contains('/') || filename.contains('\\') || filename.contains("..") || !filename.starts_with("avatar_") {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "status": "error", "message": "Invalid avatar filename" })),
        );
    }
    let path = crate::vault::target_dir(&target.id).join("profile").join(&filename);
    let _ = std::fs::remove_file(&path);
    (StatusCode::OK, Json(json!({ "status": "ok" })))
}

pub async fn check_target_now(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        Ok(None) => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "not_found", "message": "Target not found" })),
            )
        }
        Err(e) => {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(json!({ "status": "error", "message": e.to_string() })),
            )
        }
    };

    state.scheduler.clear_target_backoff(&target.id);

    match state.scheduler.check_target(&target).await {
        Ok(_) => {
            crate::api::dev_logs::push_dev_log("I", "Inspector", &format!("Checked @{} successfully", target.username));
            let fresh = state.db.get_target(&target.id).ok().flatten().unwrap_or(target);
            (StatusCode::OK, Json(json!({ "status": "ok", "target": fresh })))
        }
        Err(e) => {
            crate::api::dev_logs::push_dev_log("E", "Inspector", &format!("Check failed for @{}: {}", target.username, e));
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(json!({ "status": "error", "message": e.to_string() })),
            )
        }
    }
}

pub async fn sync_target_media(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        Ok(None) => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "not_found", "message": "Target not found" })),
            )
        }
        Err(e) => {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(json!({ "status": "error", "message": e.to_string() })),
            )
        }
    };

    let sess_owned = resolve_target_session_file(&target);

    let scheduler_clone = Arc::clone(&state.scheduler);
    let u_clone = target.username.clone();
    let id_clone = target.id.clone();
    let gw_policy = target.api_gateway_policy.clone();
    tokio::spawn(async move {
        if let Err(e) = scheduler_clone
            .trigger_full_archive(
                &u_clone,
                &id_clone,
                sess_owned.as_deref(),
                Some(gw_policy.as_str()),
            )
            .await
        {
            error!("Manual media sync failed for @{}: {}", u_clone, e);
        }
    });

    (
        StatusCode::ACCEPTED,
        Json(json!({ "status": "ok", "message": "Media sync started" })),
    )
}

#[derive(Deserialize)]
pub struct TargetPoolPayload {
    pub override_mode: Option<String>, // GLOBAL | OFF | FIXED_COUNT | PERCENTAGE | AUTO_ADAPTIVE
    pub custom_threshold: Option<i64>,
    pub custom_percent: Option<f64>,
    pub custom_digest_minutes: Option<i64>,
    pub custom_cooldown_minutes: Option<i64>,
}

pub async fn get_target_pool(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    let key = format!("target_pool:{}", id);
    let stored = state.db.get_setting(&key).unwrap_or(None);
    let config: serde_json::Value = stored
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_else(|| {
            json!({
                "override_mode": "GLOBAL",
                "custom_threshold": 50,
                "custom_percent": 0.5,
                "custom_digest_minutes": -1,
                "custom_cooldown_minutes": -1,
                "last_flushed_at": null
            })
        });
    (StatusCode::OK, Json(json!({ "status": "ok", "pool": config })))
}

pub async fn update_target_pool(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Json(payload): Json<TargetPoolPayload>,
) -> impl IntoResponse {
    let key = format!("target_pool:{}", id);
    let mode = match payload
        .override_mode
        .unwrap_or_else(|| "GLOBAL".to_string())
        .to_uppercase()
        .as_str()
    {
        "OFF" => "OFF",
        "FIXED_COUNT" => "FIXED_COUNT",
        "PERCENTAGE" => "PERCENTAGE",
        "AUTO_ADAPTIVE" => "AUTO_ADAPTIVE",
        _ => "GLOBAL",
    };
    let config = json!({
        "override_mode": mode,
        "custom_threshold": payload.custom_threshold.unwrap_or(50).clamp(1, 1_000_000),
        "custom_percent": payload.custom_percent.unwrap_or(0.5).clamp(0.01, 100.0),
        "custom_digest_minutes": payload.custom_digest_minutes.unwrap_or(-1),
        "custom_cooldown_minutes": payload.custom_cooldown_minutes.unwrap_or(-1),
        "updated_at": Utc::now().to_rfc3339()
    });
    let _ = state.db.set_setting(&key, &config.to_string());
    crate::api::dev_logs::push_dev_log("I", "PoolPolicy", &format!("Updated pool override for {} -> {}", id, mode));
    (StatusCode::OK, Json(json!({ "status": "ok", "pool": config })))
}

pub async fn flush_target_pool(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    let canonical_id = state
        .db
        .get_target(&id)
        .ok()
        .flatten()
        .map(|t| t.id)
        .unwrap_or_else(|| id.clone());
    let key = format!("target_pool:{}", canonical_id);
    let mut config: serde_json::Value = state
        .db
        .get_setting(&key)
        .unwrap_or(None)
        .or_else(|| state.db.get_setting(&format!("target_pool:{}", id)).unwrap_or(None))
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_else(|| json!({ "override_mode": "GLOBAL", "custom_threshold": 50, "custom_percent": 0.5 }));
    let now = Utc::now().to_rfc3339();
    config["last_flushed_at"] = json!(now);
    let _ = state.db.set_setting(&key, &config.to_string());
    let _ = state.db.delete_setting(&format!("target_pool_state:{}", canonical_id));
    if canonical_id != id {
        let _ = state.db.delete_setting(&format!("target_pool_state:{}", id));
    }
    crate::api::dev_logs::push_dev_log("I", "PoolPolicy", &format!("Manual pool flush/reset executed for {}", canonical_id));
    (StatusCode::OK, Json(json!({ "status": "ok", "pool": config })))
}

pub async fn get_target_logs(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    match state.db.get_change_logs(&id) {
        Ok(logs) => (StatusCode::OK, Json(json!({ "status": "ok", "logs": logs }))),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn get_target_avatars(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        Ok(None) => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "error", "message": "Target not found" })),
            );
        }
        Err(e) => {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(json!({ "status": "error", "message": e.to_string() })),
            );
        }
    };

    let safe_id = crate::vault::sanitize_id(&target.id);
    let profile_dir = crate::vault::target_dir(&target.id).join("profile");
    let mut avatars = Vec::new();

    if let Ok(entries) = std::fs::read_dir(&profile_dir) {
        for entry in entries.flatten() {
            let file_name = entry.file_name().to_string_lossy().to_string();
            if file_name.starts_with("avatar_") && file_name.ends_with(".jpg") && file_name != "avatar_current.jpg" {
                avatars.push(format!("archives/{}/profile/{}", safe_id, file_name));
            }
        }
    }

    avatars.sort();
    avatars.reverse();

    if avatars.is_empty() && profile_dir.join("avatar_current.jpg").exists() {
        avatars.push(format!("archives/{}/profile/avatar_current.jpg", safe_id));
    }

    (
        StatusCode::OK,
        Json(json!({ "status": "ok", "avatars": avatars })),
    )
}

pub async fn get_target_relationships(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        Ok(None) => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "not_found", "message": "Target not found" })),
            )
        }
        Err(e) => {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(json!({ "status": "error", "message": e.to_string() })),
            )
        }
    };

    let followers = state
        .db
        .list_relationships(&target.id, "followers")
        .unwrap_or_default();
    let following = state
        .db
        .list_relationships(&target.id, "following")
        .unwrap_or_default();
    let audits = state
        .db
        .list_follower_audits(&target.id)
        .unwrap_or_default();

    (
        StatusCode::OK,
        Json(json!({
            "status": "ok",
            "followers": followers,
            "following": following,
            "audits": audits
        })),
    )
}

pub async fn sync_target_relationships(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        Ok(None) => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "not_found", "message": "Target not found" })),
            )
        }
        Err(e) => {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(json!({ "status": "error", "message": e.to_string() })),
            )
        }
    };

    let sess_owned = resolve_target_session_file(&target);

    match state
        .scheduler
        .sync_relationships(
            &target.id,
            &target.username,
            sess_owned.as_deref(),
            Some(target.api_gateway_policy.as_str()),
        )
        .await
    {
        Ok((fl_count, fg_count)) => {
            let followers = state
                .db
                .list_relationships(&target.id, "followers")
                .unwrap_or_default();
            let following = state
                .db
                .list_relationships(&target.id, "following")
                .unwrap_or_default();
            let audits = state
                .db
                .list_follower_audits(&target.id)
                .unwrap_or_default();
            (
                StatusCode::OK,
                Json(json!({
                    "status": "ok",
                    "fetched_followers": fl_count,
                    "fetched_following": fg_count,
                    "followers": followers,
                    "following": following,
                    "audits": audits
                })),
            )
        }
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn get_target_activity_heatmap(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    axum::extract::Query(query): axum::extract::Query<ActivityHeatmapQuery>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        Ok(None) => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "not_found", "message": "Target not found" })),
            )
        }
        Err(e) => {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(json!({ "status": "error", "message": e.to_string() })),
            )
        }
    };

    let range = query.range.as_deref().unwrap_or("90d");
    let category = query.category.as_deref().unwrap_or("all");
    let tz_offset = query.tz_offset.unwrap_or(0);

    match state
        .db
        .get_target_activity_heatmap(&target.id, range, category, tz_offset)
    {
        Ok(heatmap) => (
            StatusCode::OK,
            Json(json!({
                "status": "ok",
                "username": target.username,
                "heatmap": heatmap
            })),
        ),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}


