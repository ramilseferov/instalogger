use axum::{
    extract::{Path, State},
    http::{header, StatusCode},
    response::IntoResponse,
    Json,
};
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::collections::HashSet;
use std::path::Path as FsPath;
use std::sync::Arc;

use crate::api::AppState;

#[derive(Debug, Serialize)]
pub struct TargetStorageBreakdown {
    pub target_id: String,
    pub username: String,
    pub total_bytes: u64,
    pub posts_bytes: u64,
    pub reels_bytes: u64,
    pub stories_bytes: u64,
    pub highlights_bytes: u64,
    pub avatars_bytes: u64,
    pub file_count: usize,
    pub comments_count: i64,
    pub reposts_count: i64,
}

#[derive(Deserialize)]
pub struct CleanupPayload {
    /// Supported scopes:
    /// logs | orphans | comment_media_cache | target_media | target_posts | target_reels
    /// | target_stories | target_highlights | target_avatars | target_comments
    /// | target_reposts | target_followers
    pub scope: String,
    pub target_id: Option<String>,
}

fn dir_size_and_count(path: &FsPath) -> (u64, usize) {
    let mut total = 0u64;
    let mut count = 0usize;
    if let Ok(entries) = std::fs::read_dir(path) {
        for entry in entries.flatten() {
            if entry.file_name() == ".nomedia" {
                continue;
            }
            let p = entry.path();
            if p.is_dir() {
                let (b, c) = dir_size_and_count(&p);
                total += b;
                count += c;
            } else if let Ok(meta) = entry.metadata() {
                total += meta.len();
                count += 1;
            }
        }
    }
    (total, count)
}

fn target_subdir_bytes(root_path: &FsPath, subdir: &str) -> u64 {
    let mut total = dir_size_and_count(&root_path.join(subdir)).0;
    let nested_archives = root_path.join("archives");
    if let Ok(entries) = std::fs::read_dir(&nested_archives) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_dir() {
                total += dir_size_and_count(&p.join(subdir)).0;
            }
        }
    }
    total
}

fn remove_target_subdir(root_path: &FsPath, subdir: &str) {
    let _ = std::fs::remove_dir_all(root_path.join(subdir));
    let nested_archives = root_path.join("archives");
    if let Ok(entries) = std::fs::read_dir(&nested_archives) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_dir() {
                let _ = std::fs::remove_dir_all(p.join(subdir));
            }
        }
    }
}

pub async fn get_storage_overview(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let targets = state.db.list_targets().unwrap_or_default();
    let db_bytes = std::fs::metadata("data/instalogger.db")
        .map(|m| m.len())
        .unwrap_or(0)
        + std::fs::metadata("data/instalogger.db-wal")
            .map(|m| m.len())
            .unwrap_or(0);
    let archives_root = crate::vault::archives_root();
    let (logs_bytes, _) = dir_size_and_count(FsPath::new("logs"));
    let (repost_cache_bytes, _) = dir_size_and_count(&crate::vault::repost_cache_dir());
    let (comment_cache_bytes, comment_cache_files) =
        dir_size_and_count(&crate::vault::comment_cache_dir());

    let mut per_target = Vec::new();
    let mut archives_total_bytes = 0u64;
    let mut known_dirs = HashSet::new();
    known_dirs.insert("_repost_cache".to_string());
    known_dirs.insert("_comment_media_cache".to_string());

    for t in &targets {
        let safe_id = crate::vault::sanitize_id(&t.id);
        known_dirs.insert(safe_id.clone());
        let root_path = crate::vault::target_dir(&t.id);
        let (total_bytes, file_count) = dir_size_and_count(&root_path);
        let posts_bytes = target_subdir_bytes(&root_path, "posts");
        let reels_bytes = target_subdir_bytes(&root_path, "reels");
        let stories_bytes = target_subdir_bytes(&root_path, "stories");
        let highlights_bytes = target_subdir_bytes(&root_path, "highlights");
        let avatars_bytes = target_subdir_bytes(&root_path, "profile");
        archives_total_bytes += total_bytes;

        per_target.push(TargetStorageBreakdown {
            target_id: t.id.clone(),
            username: t.username.clone(),
            total_bytes,
            posts_bytes,
            reels_bytes,
            stories_bytes,
            highlights_bytes,
            avatars_bytes,
            file_count,
            comments_count: state.db.count_comments_by_target(&t.id),
            reposts_count: state.db.count_reposts_by_target(&t.id),
        });
    }

    let mut orphan_bytes = 0u64;
    let mut orphan_dirs = 0usize;
    if let Ok(entries) = std::fs::read_dir(&archives_root) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_dir() {
                let name = entry.file_name().to_string_lossy().to_string();
                if !known_dirs.contains(&name) {
                    let (b, _) = dir_size_and_count(&p);
                    orphan_bytes += b;
                    orphan_dirs += 1;
                }
            }
        }
    }

    (
        StatusCode::OK,
        Json(json!({
            "status": "ok",
            "total_bytes": db_bytes + logs_bytes + archives_total_bytes + repost_cache_bytes + comment_cache_bytes + orphan_bytes,
            "db_bytes": db_bytes,
            "logs_bytes": logs_bytes,
            "archives_bytes": archives_total_bytes,
            "repost_cache_bytes": repost_cache_bytes,
            "comment_cache_bytes": comment_cache_bytes,
            "comment_cache_files": comment_cache_files,
            "orphan_bytes": orphan_bytes,
            "orphan_dirs": orphan_dirs,
            "vault_isolated": crate::vault::is_vault_isolated(),
            "vault_nomedia": archives_root.join(".nomedia").exists(),
            "targets": per_target
        })),
    )
}

fn require_target_id(target_id: Option<String>) -> Result<(String, String), (StatusCode, Json<serde_json::Value>)> {
    match target_id {
        Some(tid) if !tid.trim().is_empty() => {
            let safe = tid.replace('/', "").replace('\\', "").replace("..", "");
            Ok((tid, safe))
        }
        _ => Err((
            StatusCode::BAD_REQUEST,
            Json(json!({ "status": "error", "message": "target_id required" })),
        )),
    }
}

pub async fn cleanup_storage(
    State(state): State<Arc<AppState>>,
    Json(payload): Json<CleanupPayload>,
) -> impl IntoResponse {
    match payload.scope.as_str() {
        "logs" => {
            let freed_bytes = crate::api::dev_logs::clear_all_logs();
            (
                StatusCode::OK,
                Json(json!({ "status": "ok", "freed_bytes": freed_bytes })),
            )
        }
        "comment_media_cache" => {
            let cache_dir = crate::vault::comment_cache_dir();
            let _ = std::fs::remove_dir_all(&cache_dir);
            crate::vault::ensure_private_dir(&cache_dir);
            let _ = state.db.clear_all_comment_media_cache();
            crate::api::dev_logs::push_dev_log("I", "Storage", "Cleared deduplicated comment GIF/media cache");
            (StatusCode::OK, Json(json!({ "status": "ok" })))
        }
        "target_media" => {
            let (tid, safe_id) = match require_target_id(payload.target_id) {
                Ok(v) => v,
                Err(resp) => return resp,
            };
            let base = crate::vault::target_dir(&safe_id);
            for sub in ["posts", "reels", "stories", "highlights"] {
                remove_target_subdir(&base, sub);
            }
            let _ = state.db.delete_media_by_target(&tid);
            crate::api::dev_logs::push_dev_log("I", "Storage", &format!("Cleared all archived media for {}", safe_id));
            (StatusCode::OK, Json(json!({ "status": "ok" })))
        }
        "target_posts" => {
            let (tid, safe_id) = match require_target_id(payload.target_id) {
                Ok(v) => v,
                Err(resp) => return resp,
            };
            remove_target_subdir(&crate::vault::target_dir(&safe_id), "posts");
            let _ = state.db.delete_media_by_target_and_type(&tid, "post");
            crate::api::dev_logs::push_dev_log("I", "Storage", &format!("Cleared archived posts for {}", safe_id));
            (StatusCode::OK, Json(json!({ "status": "ok" })))
        }
        "target_reels" => {
            let (tid, safe_id) = match require_target_id(payload.target_id) {
                Ok(v) => v,
                Err(resp) => return resp,
            };
            remove_target_subdir(&crate::vault::target_dir(&safe_id), "reels");
            let _ = state.db.delete_media_by_target_and_type(&tid, "reel");
            crate::api::dev_logs::push_dev_log("I", "Storage", &format!("Cleared archived reels for {}", safe_id));
            (StatusCode::OK, Json(json!({ "status": "ok" })))
        }
        "target_stories" => {
            let (tid, safe_id) = match require_target_id(payload.target_id) {
                Ok(v) => v,
                Err(resp) => return resp,
            };
            remove_target_subdir(&crate::vault::target_dir(&safe_id), "stories");
            let _ = state.db.delete_media_by_target_and_type(&tid, "story");
            crate::api::dev_logs::push_dev_log("I", "Storage", &format!("Cleared archived stories for {}", safe_id));
            (StatusCode::OK, Json(json!({ "status": "ok" })))
        }
        "target_highlights" => {
            let (tid, safe_id) = match require_target_id(payload.target_id) {
                Ok(v) => v,
                Err(resp) => return resp,
            };
            remove_target_subdir(&crate::vault::target_dir(&safe_id), "highlights");
            let _ = state.db.delete_media_by_target_and_type(&tid, "highlight");
            crate::api::dev_logs::push_dev_log("I", "Storage", &format!("Cleared archived highlights for {}", safe_id));
            (StatusCode::OK, Json(json!({ "status": "ok" })))
        }
        "target_avatars" => {
            let (_tid, safe_id) = match require_target_id(payload.target_id) {
                Ok(v) => v,
                Err(resp) => return resp,
            };
            let _ = std::fs::remove_dir_all(crate::vault::target_dir(&safe_id).join("profile"));
            crate::api::dev_logs::push_dev_log("I", "Storage", &format!("Cleared avatar history for {}", safe_id));
            (StatusCode::OK, Json(json!({ "status": "ok" })))
        }
        "target_comments" => {
            let (tid, safe_id) = match require_target_id(payload.target_id) {
                Ok(v) => v,
                Err(resp) => return resp,
            };
            let _ = state.db.delete_comments_by_target(&tid);
            crate::api::dev_logs::push_dev_log("I", "Storage", &format!("Cleared archived comments for {}", safe_id));
            (StatusCode::OK, Json(json!({ "status": "ok" })))
        }
        "target_reposts" => {
            let (tid, safe_id) = match require_target_id(payload.target_id) {
                Ok(v) => v,
                Err(resp) => return resp,
            };
            let _ = state.db.delete_reposts_by_target(&tid);
            crate::api::dev_logs::push_dev_log("I", "Storage", &format!("Cleared repost records for {}", safe_id));
            (StatusCode::OK, Json(json!({ "status": "ok" })))
        }
        "target_followers" => {
            let (tid, safe_id) = match require_target_id(payload.target_id) {
                Ok(v) => v,
                Err(resp) => return resp,
            };
            let _ = state.db.delete_relationships_by_target(&tid);
            crate::api::dev_logs::push_dev_log("I", "Storage", &format!("Cleared follower/following snapshots for {}", safe_id));
            (StatusCode::OK, Json(json!({ "status": "ok" })))
        }
        "orphans" => {
            let targets = state.db.list_targets().unwrap_or_default();
            let mut known: HashSet<String> = targets
                .iter()
                .map(|t| t.id.replace('/', "").replace('\\', "").replace("..", ""))
                .collect();
            known.insert("_repost_cache".to_string());
            known.insert("_comment_media_cache".to_string());
            let mut removed = 0usize;
            let mut freed_bytes = 0u64;
            if let Ok(entries) = std::fs::read_dir(crate::vault::archives_root()) {
                for entry in entries.flatten() {
                    let p = entry.path();
                    if p.is_dir() {
                        let name = entry.file_name().to_string_lossy().to_string();
                        if !known.contains(&name) {
                            let (sz, _) = dir_size_and_count(&p);
                            if std::fs::remove_dir_all(&p).is_ok() {
                                removed += 1;
                                freed_bytes = freed_bytes.saturating_add(sz);
                            }
                        }
                    }
                }
            }
            crate::api::dev_logs::push_dev_log(
                "I",
                "Storage",
                &format!("Pruned {} orphan archive folder(s) ({} bytes)", removed, freed_bytes),
            );
            (
                StatusCode::OK,
                Json(json!({ "status": "ok", "removed": removed, "freed_bytes": freed_bytes })),
            )
        }
        _ => (
            StatusCode::BAD_REQUEST,
            Json(json!({ "status": "error", "message": "Unsupported cleanup scope" })),
        ),
    }
}

pub async fn export_target_archive_zip(
    State(state): State<Arc<AppState>>,
    Path(target_id): Path<String>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&target_id) {
        Ok(Some(t)) => t,
        _ => {
            return (
                StatusCode::NOT_FOUND,
                [(header::CONTENT_TYPE, "application/json".to_string()), (header::CONTENT_DISPOSITION, "inline".to_string())],
                b"{\"status\":\"not_found\"}".to_vec(),
            );
        }
    };

    let src_dir = crate::vault::target_dir(&target.id);
    let bytes = tokio::task::spawn_blocking(move || build_archive_zip_bytes(&src_dir))
        .await
        .unwrap_or_default();

    let safe_user: String = target
        .username
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '_' || *c == '.')
        .collect();
    (
        StatusCode::OK,
        [
            (header::CONTENT_TYPE, "application/zip".to_string()),
            (
                header::CONTENT_DISPOSITION,
                format!("attachment; filename=\"instalogger_{}.zip\"", safe_user),
            ),
        ],
        bytes,
    )
}

fn add_dir_to_zip(
    root: &FsPath,
    dir: &FsPath,
    zip: &mut zip::ZipWriter<std::io::Cursor<Vec<u8>>>,
    options: zip::write::SimpleFileOptions,
) {
    let Ok(entries) = std::fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten() {
        let name = entry.file_name();
        if name == ".nomedia" {
            continue;
        }
        let path = entry.path();
        if path.is_dir() {
            add_dir_to_zip(root, &path, zip, options);
        } else if path.is_file() {
            if let Ok(rel) = path.strip_prefix(root) {
                let rel_str = rel.to_string_lossy().replace('\\', "/");
                if zip.start_file(rel_str, options).is_ok() {
                    if let Ok(mut f) = std::fs::File::open(&path) {
                        let _ = std::io::copy(&mut f, zip);
                    }
                }
            }
        }
    }
}

fn build_archive_zip_bytes(src_dir: &FsPath) -> Vec<u8> {
    let cursor = std::io::Cursor::new(Vec::<u8>::new());
    let mut zip = zip::ZipWriter::new(cursor);
    let options = zip::write::SimpleFileOptions::default()
        .compression_method(zip::CompressionMethod::Deflated);
    if src_dir.is_dir() {
        add_dir_to_zip(src_dir, src_dir, &mut zip, options);
    }
    zip.finish().map(|c| c.into_inner()).unwrap_or_default()
}

pub async fn list_provider_health(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let mut rows = state.db.list_provider_health().unwrap_or_default();
    let defaults = ["yt-dlp", "gallery-dl", "instaloader-http"];
    for d in defaults {
        if !rows.iter().any(|r| r.provider_id == d) {
            rows.push(crate::models::ProviderHealth {
                provider_id: d.to_string(),
                status: "healthy".to_string(),
                consecutive_failures: 0,
                cooldown_until: 0,
                success_count: 0,
                failure_count: 0,
                last_error: None,
                updated_at: chrono::Utc::now(),
            });
        }
    }
    (
        StatusCode::OK,
        Json(json!({ "status": "ok", "providers": rows })),
    )
}

pub async fn reset_provider_health(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let _ = state.db.reset_provider_health();
    (StatusCode::OK, Json(json!({ "status": "ok" })))
}
