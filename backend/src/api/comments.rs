use axum::{
    extract::{Path, Query, State},
    http::{header, StatusCode},
    response::IntoResponse,
    Json,
};
use serde::Deserialize;
use serde_json::json;
use std::sync::Arc;

use crate::api::AppState;
use crate::models::PostComment;

#[derive(Deserialize)]
pub struct ExportQuery {
    pub format: Option<String>,
}

pub async fn list_post_comments(
    State(state): State<Arc<AppState>>,
    Path((_target_id, shortcode)): Path<(String, String)>,
) -> impl IntoResponse {
    match state.db.list_post_comments(&shortcode) {
        Ok(comments) => (
            StatusCode::OK,
            Json(json!({ "status": "ok", "comments": comments, "count": comments.len() })),
        ),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn sync_post_comments(
    State(state): State<Arc<AppState>>,
    Path((target_id, shortcode)): Path<(String, String)>,
) -> impl IntoResponse {
    let target = match state.db.get_target(&target_id) {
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

    let session_file = format!("sessions/session_{}.json", target.username);
    let session_path = if std::path::Path::new(&session_file).exists() {
        Some(session_file.as_str())
    } else if std::path::Path::new("sessions/instagram_session.json").exists() {
        Some("sessions/instagram_session.json")
    } else {
        None
    };

    match state
        .scheduler
        .worker
        .fetch_comments(&shortcode, session_path, 200)
        .await
    {
        Ok(fetched) => {
            let mapped: Vec<PostComment> = fetched
                .into_iter()
                .map(|c| PostComment {
                    id: c.id,
                    post_id: shortcode.clone(),
                    target_id: target.id.clone(),
                    parent_comment_id: c.parent_comment_id,
                    author_username: c.author_username,
                    author_full_name: c.author_full_name,
                    is_verified: c.is_verified,
                    text: c.text,
                    like_count: c.like_count,
                    reply_count: c.reply_count,
                    created_at: c.created_at,
                    collection_status: c.collection_status,
                    media_key: c.media_key,
                    media_type: c.media_type,
                    media_url: c.media_url,
                    media_preview_url: c.media_preview_url,
                    media_width: c.media_width,
                    media_height: c.media_height,
                    media_title: c.media_title,
                })
                .collect();
            let _ = state.db.upsert_post_comments(&mapped);
            // Silently record deduplicated GIF metadata in background (zero eager binary downloads)
            let db_bg = state.db.clone();
            let mapped_bg = mapped.clone();
            tokio::spawn(async move {
                let _ = db_bg.upsert_comment_media_assets(&mapped_bg);
            });
            let stored = state.db.list_post_comments(&shortcode).unwrap_or(mapped);
            (
                StatusCode::OK,
                Json(json!({ "status": "ok", "comments": stored, "count": stored.len() })),
            )
        }
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn export_post_comments(
    State(state): State<Arc<AppState>>,
    Path((_target_id, shortcode)): Path<(String, String)>,
    Query(query): Query<ExportQuery>,
) -> impl IntoResponse {
    let comments = state.db.list_post_comments(&shortcode).unwrap_or_default();
    let fmt = query.format.unwrap_or_else(|| "json".to_string()).to_lowercase();
    let safe_code: String = shortcode
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '_' || *c == '-')
        .collect();

    match fmt.as_str() {
        "csv" => {
            let mut out = String::from("id,parent_id,author,verified,likes,replies,created_at,media_key,media_type,media_url,text\n");
            for c in &comments {
                let esc = c.text.replace('"', "\"\"").replace('\n', " ");
                out.push_str(&format!(
                    "\"{}\",\"{}\",\"{}\",{},{},{},\"{}\",\"{}\",\"{}\",\"{}\",\"{}\"\n",
                    c.id,
                    c.parent_comment_id.as_deref().unwrap_or(""),
                    c.author_username,
                    c.is_verified,
                    c.like_count,
                    c.reply_count,
                    c.created_at,
                    c.media_key.as_deref().unwrap_or(""),
                    c.media_type.as_deref().unwrap_or(""),
                    c.media_url.as_deref().unwrap_or(""),
                    esc
                ));
            }
            (
                StatusCode::OK,
                [
                    (header::CONTENT_TYPE, "text/csv; charset=utf-8".to_string()),
                    (
                        header::CONTENT_DISPOSITION,
                        format!("attachment; filename=\"comments_{}.csv\"", safe_code),
                    ),
                ],
                out,
            )
        }
        "md" => {
            let mut out = format!("# Comments for /p/{}\n\nTotal: {}\n\n", safe_code, comments.len());
            for c in &comments {
                let prefix = if c.parent_comment_id.is_some() { "  - " } else { "- " };
                let media_part = match c.media_url.as_deref() {
                    Some(u) if !u.is_empty() => format!(" ![GIF]({})", u),
                    _ => String::new(),
                };
                out.push_str(&format!(
                    "{}**@{}** ({} likes · {}): {}{}\n",
                    prefix, c.author_username, c.like_count, c.created_at, c.text, media_part
                ));
            }
            (
                StatusCode::OK,
                [
                    (header::CONTENT_TYPE, "text/markdown; charset=utf-8".to_string()),
                    (
                        header::CONTENT_DISPOSITION,
                        format!("attachment; filename=\"comments_{}.md\"", safe_code),
                    ),
                ],
                out,
            )
        }
        "txt" => {
            let mut out = format!("Comments for /p/{} ({})\n\n", safe_code, comments.len());
            for c in &comments {
                let indent = if c.parent_comment_id.is_some() { "  -> " } else { "" };
                let media_part = match c.media_url.as_deref() {
                    Some(u) if !u.is_empty() => format!(" [GIF: {}]", u),
                    _ => String::new(),
                };
                out.push_str(&format!(
                    "{}@{} [{} likes | {}]: {}{}\n",
                    indent, c.author_username, c.like_count, c.created_at, c.text, media_part
                ));
            }
            (
                StatusCode::OK,
                [
                    (header::CONTENT_TYPE, "text/plain; charset=utf-8".to_string()),
                    (
                        header::CONTENT_DISPOSITION,
                        format!("attachment; filename=\"comments_{}.txt\"", safe_code),
                    ),
                ],
                out,
            )
        }
        _ => {
            let body = serde_json::to_string_pretty(&json!({
                "shortcode": safe_code,
                "count": comments.len(),
                "comments": comments
            }))
            .unwrap_or_else(|_| "{}".to_string());
            (
                StatusCode::OK,
                [
                    (header::CONTENT_TYPE, "application/json; charset=utf-8".to_string()),
                    (
                        header::CONTENT_DISPOSITION,
                        format!("attachment; filename=\"comments_{}.json\"", safe_code),
                    ),
                ],
                body,
            )
        }
    }
}

fn sanitize_dedup_key(raw: &str) -> String {
    raw.chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '_' || *c == '-')
        .take(64)
        .collect()
}

fn detect_media_format(bytes: &[u8], fallback_url: &str) -> (&'static str, &'static str) {
    if bytes.len() >= 6 && (&bytes[0..6] == b"GIF87a" || &bytes[0..6] == b"GIF89a") {
        return ("gif", "image/gif");
    }
    if bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        return ("webp", "image/webp");
    }
    if bytes.len() >= 8 && &bytes[0..4] == b"\x89PNG" {
        return ("png", "image/png");
    }
    if bytes.len() >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF {
        return ("jpg", "image/jpeg");
    }
    let lower = fallback_url.to_lowercase();
    if lower.contains(".webp") {
        ("webp", "image/webp")
    } else if lower.contains(".png") {
        ("png", "image/png")
    } else if lower.contains(".jpg") || lower.contains(".jpeg") {
        ("jpg", "image/jpeg")
    } else {
        ("gif", "image/gif")
    }
}

async fn resolve_cached_comment_media_bytes(
    state: &AppState,
    dedup_key: &str,
) -> Result<(Vec<u8>, &'static str, &'static str), StatusCode> {
    let asset = state
        .db
        .get_comment_media_asset(dedup_key)
        .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?
        .ok_or(StatusCode::NOT_FOUND)?;

    // 1. Check single-copy deduplicated disk cache first
    if let Some(rel_path) = asset.cache_relative_path.as_deref() {
        let full_path = std::path::Path::new("archives").join(rel_path);
        if let Ok(bytes) = tokio::fs::read(&full_path).await {
            if !bytes.is_empty() {
                let (ext, mime) = detect_media_format(&bytes, &asset.remote_url);
                let _ = state
                    .db
                    .touch_comment_media_cache(dedup_key, rel_path, bytes.len() as i64);
                return Ok((bytes, ext, mime));
            }
        }
    }

    // 2. Cache miss -> fetch ONCE from cloud, store single shared copy in bounded LRU cache
    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(18))
        .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
        .build()
        .map_err(|_| StatusCode::BAD_GATEWAY)?;

    let resp = client
        .get(&asset.remote_url)
        .header("Accept", "image/gif,image/webp,image/apng,image/*,*/*;q=0.8")
        .send()
        .await
        .map_err(|_| StatusCode::BAD_GATEWAY)?;

    if !resp.status().is_success() {
        return Err(StatusCode::BAD_GATEWAY);
    }

    let bytes = resp
        .bytes()
        .await
        .map_err(|_| StatusCode::BAD_GATEWAY)?
        .to_vec();
    if bytes.is_empty() {
        return Err(StatusCode::BAD_GATEWAY);
    }

    let (ext, mime) = detect_media_format(&bytes, &asset.remote_url);
    let safe_key = sanitize_dedup_key(dedup_key);
    let rel_path = format!("_comment_media_cache/{}.{}", safe_key, ext);
    let full_path = std::path::Path::new("archives").join(&rel_path);
    if let Some(parent) = full_path.parent() {
        let _ = tokio::fs::create_dir_all(parent).await;
    }
    if tokio::fs::write(&full_path, &bytes).await.is_ok() {
        if let Ok(evicted) = state
            .db
            .touch_comment_media_cache(dedup_key, &rel_path, bytes.len() as i64)
        {
            for old_rel in evicted {
                let _ = tokio::fs::remove_file(std::path::Path::new("archives").join(old_rel)).await;
            }
        }
    }

    Ok((bytes, ext, mime))
}

/// Cloud-first, single-copy deduplicated cache proxy for inline/lightbox comment GIFs.
pub async fn serve_comment_media(
    State(state): State<Arc<AppState>>,
    Path(dedup_key): Path<String>,
) -> impl IntoResponse {
    match resolve_cached_comment_media_bytes(&state, &dedup_key).await {
        Ok((bytes, _ext, mime)) => (
            StatusCode::OK,
            [
                (header::CONTENT_TYPE, mime.to_string()),
                (header::CACHE_CONTROL, "public, max-age=604800".to_string()),
            ],
            bytes,
        )
            .into_response(),
        Err(status) => status.into_response(),
    }
}

/// Explicit on-demand download endpoint for comment GIFs (triggered only when user requests download).
pub async fn download_comment_media(
    State(state): State<Arc<AppState>>,
    Path(dedup_key): Path<String>,
) -> impl IntoResponse {
    let safe_key = sanitize_dedup_key(&dedup_key);
    match resolve_cached_comment_media_bytes(&state, &dedup_key).await {
        Ok((bytes, ext, mime)) => (
            StatusCode::OK,
            [
                (header::CONTENT_TYPE, mime.to_string()),
                (
                    header::CONTENT_DISPOSITION,
                    format!("attachment; filename=\"instalogger_{}.{}\"", safe_key, ext),
                ),
            ],
            bytes,
        )
            .into_response(),
        Err(status) => status.into_response(),
    }
}
