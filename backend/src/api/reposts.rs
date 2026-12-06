use axum::{
    extract::{Path, State},
    http::StatusCode,
    response::IntoResponse,
    Json,
};
use chrono::Utc;
use serde::Serialize;
use serde_json::json;
use std::path::Path as FsPath;
use std::sync::Arc;

use crate::api::AppState;
use crate::models::RepostRecord;

#[derive(Debug, Serialize)]
pub struct EnrichedRepostItem {
    #[serde(flatten)]
    pub record: RepostRecord,
    pub quick_source: String, // own_archive | cross_archive | repost_cache | online_only
    pub archive_owner_username: Option<String>,
}

fn dir_stats(dir: &FsPath) -> (u64, usize) {
    let mut bytes = 0u64;
    let mut count = 0usize;
    if let Ok(entries) = std::fs::read_dir(dir) {
        for entry in entries.flatten() {
            if entry.file_name() == ".nomedia" {
                continue;
            }
            let p = entry.path();
            if p.is_file() {
                if let Ok(meta) = entry.metadata() {
                    bytes += meta.len();
                    count += 1;
                }
            }
        }
    }
    (bytes, count)
}

fn to_web_archive_url(rel: &str) -> String {
    let clean = rel.trim_start_matches('/');
    if clean.starts_with("archives/") {
        format!("/{}", clean)
    } else {
        format!("/archives/{}", clean)
    }
}

pub fn enforce_repost_cache_limits(state: &AppState) {
    let max_mb = state
        .db
        .get_setting("reposts_cache_max_mb")
        .ok()
        .flatten()
        .and_then(|v| v.parse::<i64>().ok())
        .unwrap_or(250)
        .clamp(50, 2048);
    let retention_days = state
        .db
        .get_setting("reposts_cache_retention_days")
        .ok()
        .flatten()
        .and_then(|v| v.parse::<i64>().ok())
        .unwrap_or(30)
        .clamp(1, 365);

    let max_bytes = max_mb * 1024 * 1024;
    let cutoff_ts = Utc::now().timestamp() - (retention_days * 86_400);

    let cached = state.db.list_cached_reposts_lru().unwrap_or_default();
    let mut active: Vec<RepostRecord> = Vec::new();
    let mut total_bytes: i64 = 0;

    for item in cached {
        let Some(ref rel) = item.cache_relative_path else {
            continue;
        };
        let Some(p) = crate::vault::resolve_archive_path(rel) else {
            let _ = state.db.update_repost_cache(&item.id, None, 0, None);
            continue;
        };
        if !p.exists() {
            let _ = state.db.update_repost_cache(&item.id, None, 0, None);
            continue;
        }
        let accessed = item.last_accessed_at.unwrap_or(item.first_seen_at);
        if accessed < cutoff_ts {
            let _ = std::fs::remove_file(&p);
            let _ = state.db.update_repost_cache(&item.id, None, 0, None);
            continue;
        }
        let fsize = std::fs::metadata(&p).map(|m| m.len() as i64).unwrap_or(item.cache_size_bytes);
        total_bytes += fsize;
        active.push(item);
    }

    for item in active {
        if total_bytes <= max_bytes {
            break;
        }
        if let Some(ref rel) = item.cache_relative_path {
            if let Some(p) = crate::vault::resolve_archive_path(rel) {
                let fsize = std::fs::metadata(&p).map(|m| m.len() as i64).unwrap_or(item.cache_size_bytes);
                let _ = std::fs::remove_file(&p);
                let _ = state.db.update_repost_cache(&item.id, None, 0, None);
                total_bytes = (total_bytes - fsize).max(0);
            }
        }
    }
}

pub async fn list_target_reposts(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        _ => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "error", "error": "Target not found" })),
            );
        }
    };

    let reuse_archives = state
        .db
        .get_setting("reposts_reuse_archives")
        .ok()
        .flatten()
        .map(|v| v != "false")
        .unwrap_or(true);

    let records = state.db.list_reposts_by_target(&target.id).unwrap_or_default();
    let mut enriched = Vec::with_capacity(records.len());

    for r in records {
        let mut quick_source = "online_only".to_string();
        let mut archive_owner_username: Option<String> = None;

        if reuse_archives {
            if let Ok(Some((media, owner_u))) =
                state.db.find_completed_archive_by_shortcode(&r.original_shortcode, &target.id)
            {
                if crate::vault::resolve_archive_path(&media.relative_file_path)
                    .is_some_and(|p| p.exists())
                {
                    if media.target_id == target.id {
                        quick_source = "own_archive".to_string();
                    } else {
                        quick_source = "cross_archive".to_string();
                    }
                    archive_owner_username = Some(owner_u);
                }
            }
        }

        if quick_source == "online_only" {
            if let Some(ref rel) = r.cache_relative_path {
                if !rel.is_empty()
                    && crate::vault::resolve_archive_path(rel).is_some_and(|p| p.exists())
                {
                    quick_source = "repost_cache".to_string();
                }
            }
        }

        enriched.push(EnrichedRepostItem {
            record: r,
            quick_source,
            archive_owner_username,
        });
    }

    (
        StatusCode::OK,
        Json(json!({
            "status": "ok",
            "reposts": enriched,
            "count": enriched.len()
        })),
    )
}

pub async fn sync_target_reposts_now(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        _ => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "error", "error": "Target not found" })),
            );
        }
    };

    match state.scheduler.sync_target_reposts(&target, true).await {
        Ok(count) => (
            StatusCode::OK,
            Json(json!({ "status": "ok", "synced_count": count })),
        ),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "error": e.to_string() })),
        ),
    }
}

pub async fn open_repost(
    State(state): State<Arc<AppState>>,
    Path((id, repost_id)): Path<(String, String)>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&id) {
        Ok(Some(t)) => t,
        _ => {
            return (
                StatusCode::NOT_FOUND,
                Json(json!({ "status": "error", "error": "Target not found" })),
            );
        }
    };

    let Some(repost) = state.db.get_repost(&repost_id).ok().flatten() else {
        return (
            StatusCode::NOT_FOUND,
            Json(json!({ "status": "error", "error": "Repost not found" })),
        );
    };
    if repost.target_id != target.id {
        return (
            StatusCode::NOT_FOUND,
            Json(json!({ "status": "error", "error": "Repost not found for this target" })),
        );
    }

    let reuse_archives = state
        .db
        .get_setting("reposts_reuse_archives")
        .ok()
        .flatten()
        .map(|v| v != "false")
        .unwrap_or(true);
    let cache_on_open = state
        .db
        .get_setting("reposts_cache_on_open")
        .ok()
        .flatten()
        .map(|v| v != "false")
        .unwrap_or(true);
    let now_ts = Utc::now().timestamp();

    // TIER 1: Own or Cross-Account Archived Media Match (ZERO duplicate download)
    if reuse_archives {
        if let Ok(Some((media, owner_u))) = state
            .db
            .find_completed_archive_by_shortcode(&repost.original_shortcode, &target.id)
        {
            if crate::vault::resolve_archive_path(&media.relative_file_path)
                .is_some_and(|p| p.exists())
            {
                let source = if media.target_id == target.id {
                    "own_archive"
                } else {
                    "cross_archive"
                };
                let _ = state.db.touch_repost_accessed(&repost.id, now_ts);
                return (
                    StatusCode::OK,
                    Json(json!({
                        "status": "ok",
                        "source": source,
                        "owner_username": owner_u,
                        "media_url": to_web_archive_url(&media.relative_file_path),
                        "media_type": media.media_type,
                        "cached_now": false,
                    })),
                );
            }
        }
    }

    // TIER 2: Existing Repost Cache Hit
    if let Some(ref rel) = repost.cache_relative_path {
        if !rel.is_empty() && crate::vault::resolve_archive_path(rel).is_some_and(|p| p.exists()) {
            let _ = state.db.touch_repost_accessed(&repost.id, now_ts);
            return (
                StatusCode::OK,
                Json(json!({
                    "status": "ok",
                    "source": "repost_cache",
                    "owner_username": repost.original_author_username,
                    "media_url": to_web_archive_url(rel),
                    "media_type": repost.media_type,
                    "cached_now": false,
                })),
            );
        }
    }

    // Vanished before ever opened and not found in any tracked archive
    if repost.is_vanished {
        return (
            StatusCode::OK,
            Json(json!({
                "status": "ok",
                "source": "removed_before_open",
                "owner_username": repost.original_author_username,
                "media_url": null,
                "media_type": repost.media_type,
                "cached_now": false,
            })),
        );
    }

    // TIER 3: On-Demand Resolve & Optional Cache Write
    let sess_owned = crate::api::targets::resolve_target_session_file(&target);
    let session_path = sess_owned.as_deref();
    let quality = state
        .db
        .get_setting("yt_dlp_quality")
        .ok()
        .flatten()
        .unwrap_or_else(|| "BEST".to_string());

    let repost_cache = crate::vault::repost_cache_dir();
    crate::vault::ensure_private_dir(&repost_cache);
    let repost_cache_str = repost_cache.to_string_lossy().to_string();

    match state
        .scheduler
        .worker
        .resolve_repost_media(
            &repost.original_shortcode,
            &repost.media_type,
            session_path,
            &repost_cache_str,
            cache_on_open,
            &quality,
            Some(target.api_gateway_policy.as_str()),
        )
        .await
    {
        Ok(res) if res.status == "ok" => {
            if res.cached {
                if let Some(ref rel_path) = res.relative_cache_path {
                    let _ = state.db.update_repost_cache(
                        &repost.id,
                        Some(rel_path),
                        res.file_size_bytes,
                        Some(now_ts),
                    );
                    enforce_repost_cache_limits(&state);
                    return (
                        StatusCode::OK,
                        Json(json!({
                            "status": "ok",
                            "source": "online_cached_now",
                            "owner_username": res.author_username.unwrap_or(repost.original_author_username),
                            "media_url": to_web_archive_url(rel_path),
                            "media_type": res.media_type.unwrap_or(repost.media_type),
                            "cached_now": true,
                        })),
                    );
                }
            }

            if let Some(url) = res.media_url {
                return (
                    StatusCode::OK,
                    Json(json!({
                        "status": "ok",
                        "source": "online_stream",
                        "owner_username": res.author_username.unwrap_or(repost.original_author_username),
                        "media_url": url,
                        "media_type": res.media_type.unwrap_or(repost.media_type),
                        "cached_now": false,
                    })),
                );
            }

            (
                StatusCode::OK,
                Json(json!({
                    "status": "error",
                    "source": "error",
                    "error": res.error.unwrap_or_else(|| "Could not resolve media".to_string())
                })),
            )
        }
        Ok(res) => (
            StatusCode::OK,
            Json(json!({
                "status": "error",
                "source": "error",
                "error": res.error.unwrap_or_else(|| "Could not resolve media".to_string())
            })),
        ),
        Err(e) => (
            StatusCode::OK,
            Json(json!({
                "status": "error",
                "source": "error",
                "error": e.to_string()
            })),
        ),
    }
}

pub async fn get_repost_cache_stats(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let max_mb = state
        .db
        .get_setting("reposts_cache_max_mb")
        .ok()
        .flatten()
        .and_then(|v| v.parse::<i64>().ok())
        .unwrap_or(250)
        .clamp(50, 2048);
    let retention_days = state
        .db
        .get_setting("reposts_cache_retention_days")
        .ok()
        .flatten()
        .and_then(|v| v.parse::<i64>().ok())
        .unwrap_or(30)
        .clamp(1, 365);

    let (total_bytes, item_count) = dir_stats(&crate::vault::repost_cache_dir());

    (
        StatusCode::OK,
        Json(json!({
            "status": "ok",
            "total_bytes": total_bytes,
            "max_bytes": max_mb * 1024 * 1024,
            "max_mb": max_mb,
            "item_count": item_count,
            "retention_days": retention_days,
        })),
    )
}

pub async fn clear_repost_cache(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let cache_dir = crate::vault::repost_cache_dir();
    let (before_bytes, _) = dir_stats(&cache_dir);
    if cache_dir.exists() {
        let _ = std::fs::remove_dir_all(&cache_dir);
    }
    crate::vault::ensure_private_dir(&cache_dir);
    let _ = state.db.clear_all_repost_cache_metadata();
    crate::api::dev_logs::push_dev_log(
        "I",
        "RepostCache",
        &format!("Cleared repost cache ({} bytes freed)", before_bytes),
    );
    (
        StatusCode::OK,
        Json(json!({
            "status": "ok",
            "freed_bytes": before_bytes,
            "total_bytes": 0,
            "item_count": 0
        })),
    )
}
