use axum::{
    extract::{Path, Query, State},
    http::{header, StatusCode},
    response::IntoResponse,
    Json,
};
use chrono::Utc;
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use tokio::sync::Semaphore;
use tokio::task::JoinSet;

use crate::api::AppState;
use crate::models::PostComment;

#[derive(Deserialize)]
pub struct ExportQuery {
    pub format: Option<String>,
}

#[derive(Deserialize)]
pub struct SyncCommentsQuery {
    pub limit: Option<usize>,
}

#[derive(Deserialize)]
pub struct BatchArchivePayload {
    pub limit_per_post: Option<usize>,
    pub max_posts: Option<usize>,
    pub shortcodes: Option<Vec<String>>,
    pub concurrency: Option<usize>,
}

pub(crate) fn resolve_comment_limit(requested: Option<usize>, default_setting: usize) -> usize {
    let raw = requested.unwrap_or(default_setting);
    if raw == 0 {
        20_000
    } else {
        raw.clamp(1, 50_000)
    }
}

#[derive(Deserialize)]
pub struct AddCommentTrackerPayload {
    pub target_id: Option<String>,
    pub tracked_username: String,
    pub note: Option<String>,
}

#[derive(Deserialize)]
pub struct ToggleCommentTrackerPayload {
    pub enabled: bool,
}

#[derive(Debug, Clone, Serialize)]
pub struct BatchArchiveStatus {
    pub target_id: String,
    pub running: bool,
    pub cancelled: bool,
    pub total_posts: usize,
    pub processed_posts: usize,
    pub succeeded_posts: usize,
    pub failed_posts: usize,
    pub total_comments_collected: usize,
    pub current_shortcode: Option<String>,
    pub last_error: Option<String>,
    pub updated_at: String,
}

struct BatchJobEntry {
    status: BatchArchiveStatus,
    cancel_flag: Arc<AtomicBool>,
}

fn batch_jobs() -> &'static Mutex<HashMap<String, BatchJobEntry>> {
    static JOBS: OnceLock<Mutex<HashMap<String, BatchJobEntry>>> = OnceLock::new();
    JOBS.get_or_init(|| Mutex::new(HashMap::new()))
}

#[derive(Deserialize)]
pub struct ListTargetCommentsQuery {
    pub limit: Option<usize>,
}

pub async fn list_target_comments(
    State(state): State<Arc<AppState>>,
    Path(target_id): Path<String>,
    Query(q): Query<ListTargetCommentsQuery>,
) -> impl IntoResponse {
    match state.db.list_target_comments(&target_id) {
        Ok(mut comments) => {
            let total = comments.len();
            if let Some(lim) = q.limit {
                if lim > 0 && comments.len() > lim {
                    comments.truncate(lim);
                }
            }
            (
                StatusCode::OK,
                Json(json!({
                    "status": "ok",
                    "comments": comments,
                    "count": comments.len(),
                    "total": total
                })),
            )
        }
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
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

async fn run_single_post_comment_sync(
    state: &AppState,
    target: &crate::models::Target,
    shortcode: &str,
    limit: usize,
) -> Result<(Vec<PostComment>, String, Vec<String>, Option<String>, usize, usize), String> {
    let target_id = target.id.as_str();
    let target_username = target.username.as_str();
    let session_opt = crate::api::targets::resolve_target_session_file(target);
    let detailed = state
        .scheduler
        .worker
        .fetch_comments_detailed(
            shortcode,
            session_opt.as_deref(),
            limit,
            Some(target.api_gateway_policy.as_str()),
        )
        .await
        .map_err(|e| {
            crate::api::dev_logs::push_dev_log(
                "E",
                "CommentsAPI",
                &format!("sync_post_comments({}) worker error: {}", shortcode, e),
            );
            e.to_string()
        })?;

    let now_iso = Utc::now().to_rfc3339();
    let existing_ids: std::collections::HashSet<String> = state
        .db
        .list_post_comments(shortcode)
        .unwrap_or_default()
        .into_iter()
        .map(|c| c.id)
        .collect();

    let is_authoritative_complete = !detailed.comments.is_empty()
        && detailed
            .comments
            .iter()
            .all(|c| c.collection_status == "complete");

    let mapped: Vec<PostComment> = detailed
        .comments
        .into_iter()
        .map(|c| PostComment {
            id: c.id,
            post_id: shortcode.to_string(),
            target_id: target_id.to_string(),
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
            is_deleted: false,
            deleted_at: None,
            first_seen_at: Some(now_iso.clone()),
            last_seen_at: Some(now_iso.clone()),
        })
        .collect();

    if !mapped.is_empty() {
        let _ = state.db.upsert_post_comments(&mapped);
    }

    // Deleted-comment diffing only when we have a complete non-empty snapshot
    let deleted_count = if is_authoritative_complete {
        let seen_ids: Vec<String> = mapped.iter().map(|c| c.id.clone()).collect();
        state
            .db
            .mark_missing_comments_deleted(shortcode, &seen_ids)
            .unwrap_or(0)
    } else {
        0
    };

    // Match newly discovered comments against enabled comment trackers
    let mut tracker_hits = 0usize;
    if let Ok(trackers) = state.db.list_comment_trackers() {
        let active: Vec<_> = trackers
            .into_iter()
            .filter(|t| {
                t.enabled
                    && t.target_id
                        .as_deref()
                        .map(|tid| tid.is_empty() || tid == target_id)
                        .unwrap_or(true)
            })
            .collect();
        if !active.is_empty() {
            for c in &mapped {
                if existing_ids.contains(&c.id) {
                    continue;
                }
                let author_lower = c.author_username.trim().to_lowercase();
                if active.iter().any(|t| t.tracked_username == author_lower) {
                    tracker_hits += 1;
                    let preview: String = c.text.chars().take(120).collect();
                    let _ = state.db.insert_notification(
                        target_id,
                        target_username,
                        "comment_tracker_hit",
                        &format!("Tracked commenter @{} on @{}", c.author_username, target_username),
                        &format!("/p/{}: {}", shortcode, preview),
                    );
                }
            }
        }
    }

    // Silently record deduplicated GIF metadata in background (zero eager binary downloads)
    if !mapped.is_empty() {
        let db_bg = state.db.clone();
        let mapped_bg = mapped.clone();
        tokio::spawn(async move {
            let _ = db_bg.upsert_comment_media_assets(&mapped_bg);
        });
    }

    let stored = state.db.list_post_comments(shortcode).unwrap_or(mapped);
    if detailed.error_message.is_some() || stored.is_empty() {
        crate::api::dev_logs::push_dev_log(
            "W",
            "CommentsAPI",
            &format!(
                "sync_post_comments({}) stored={} source={} err={:?} diag={}",
                shortcode,
                stored.len(),
                detailed.source,
                detailed.error_message,
                detailed.diagnostics.join(" | ")
            ),
        );
    } else {
        crate::api::dev_logs::push_dev_log(
            "I",
            "CommentsAPI",
            &format!(
                "sync_post_comments({}) OK: stored={} source={} deleted={} tracker_hits={}",
                shortcode,
                stored.len(),
                detailed.source,
                deleted_count,
                tracker_hits
            ),
        );
    }

    Ok((
        stored,
        detailed.source,
        detailed.diagnostics,
        detailed.error_message,
        deleted_count,
        tracker_hits,
    ))
}

pub async fn sync_post_comments(
    State(state): State<Arc<AppState>>,
    Path((target_id, shortcode)): Path<(String, String)>,
    Query(query): Query<SyncCommentsQuery>,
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

    let default_limit = state
        .db
        .get_setting("comment_archive_max_per_post")
        .ok()
        .flatten()
        .and_then(|v| v.parse::<usize>().ok())
        .unwrap_or(0);
    let limit = resolve_comment_limit(query.limit, default_limit);

    match run_single_post_comment_sync(&state, &target, &shortcode, limit).await
    {
        Ok((stored, source, diagnostics, error_message, deleted_count, tracker_hits)) => (
            StatusCode::OK,
            Json(json!({
                "status": "ok",
                "comments": stored,
                "count": stored.len(),
                "source": source,
                "diagnostics": diagnostics,
                "error_message": error_message,
                "deleted_count": deleted_count,
                "tracker_hits": tracker_hits
            })),
        ),
        Err(msg) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": msg })),
        ),
    }
}

pub async fn archive_all_target_comments(
    State(state): State<Arc<AppState>>,
    Path(target_id): Path<String>,
    payload: Option<Json<BatchArchivePayload>>,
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

    let already_running = batch_jobs()
        .lock()
        .ok()
        .and_then(|m| m.get(&target.id).map(|e| e.status.running))
        .unwrap_or(false);
    if already_running {
        return (
            StatusCode::CONFLICT,
            Json(json!({ "status": "already_running", "message": "Batch comment archive already running for this target" })),
        );
    }

    let req = payload.map(|p| p.0);
    let default_limit = state
        .db
        .get_setting("comment_archive_max_per_post")
        .ok()
        .flatten()
        .and_then(|v| v.parse::<usize>().ok())
        .unwrap_or(0);
    let default_concurrency = state
        .db
        .get_setting("comment_archive_concurrency")
        .ok()
        .flatten()
        .and_then(|v| v.parse::<usize>().ok())
        .unwrap_or(2);
    let limit_per_post = resolve_comment_limit(
        req.as_ref().and_then(|r| r.limit_per_post),
        default_limit,
    );
    let concurrency = req
        .as_ref()
        .and_then(|r| r.concurrency)
        .unwrap_or(default_concurrency)
        .clamp(1, 6);
    let max_posts = match req.as_ref().and_then(|r| r.max_posts) {
        Some(0) | None => 5_000,
        Some(n) => n.clamp(1, 5_000),
    };

    let mut seen_shortcodes = std::collections::HashSet::new();
    let shortcodes: Vec<String> = if let Some(explicit) = req
        .as_ref()
        .and_then(|r| r.shortcodes.as_ref())
        .filter(|list| !list.is_empty())
    {
        explicit
            .iter()
            .map(|raw| {
                let trimmed = raw.trim();
                trimmed
                    .strip_prefix("post_")
                    .or_else(|| trimmed.strip_prefix("reel_"))
                    .unwrap_or(trimmed)
                    .split('/')
                    .next()
                    .unwrap_or("")
                    .split('?')
                    .next()
                    .unwrap_or("")
                    .trim()
                    .to_string()
            })
            .filter(|sc| !sc.is_empty() && seen_shortcodes.insert(sc.clone()))
            .take(max_posts)
            .collect()
    } else {
        let all_media = state
            .db
            .list_media_by_target(&target.id, None)
            .unwrap_or_default();
        all_media
            .into_iter()
            .filter(|m| m.media_type == "post" || m.media_type == "reel")
            .map(|m| {
                m.id.strip_prefix("post_")
                    .or_else(|| m.id.strip_prefix("reel_"))
                    .unwrap_or(&m.id)
                    .to_string()
            })
            .filter(|sc| !sc.is_empty() && seen_shortcodes.insert(sc.clone()))
            .take(max_posts)
            .collect()
    };

    let total_posts = shortcodes.len();
    let cancel_flag = Arc::new(AtomicBool::new(false));
    let init_status = BatchArchiveStatus {
        target_id: target.id.clone(),
        running: total_posts > 0,
        cancelled: false,
        total_posts,
        processed_posts: 0,
        succeeded_posts: 0,
        failed_posts: 0,
        total_comments_collected: 0,
        current_shortcode: shortcodes.first().cloned(),
        last_error: None,
        updated_at: Utc::now().to_rfc3339(),
    };

    if let Ok(mut map) = batch_jobs().lock() {
        map.insert(
            target.id.clone(),
            BatchJobEntry {
                status: init_status.clone(),
                cancel_flag: cancel_flag.clone(),
            },
        );
    }

    if total_posts == 0 {
        return (
            StatusCode::OK,
            Json(json!({ "status": "ok", "job": init_status })),
        );
    }

    let state_bg = state.clone();
    let target_bg = target.clone();
    let tid = target.id.clone();
    let tuser = target.username.clone();
    tokio::spawn(async move {
        crate::api::dev_logs::push_dev_log(
            "I",
            "CommentsBatch",
            &format!(
                "Starting batch comment archive for @{} ({} posts, limit={}, concurrency={})",
                tuser, total_posts, limit_per_post, concurrency
            ),
        );
        let sem = Arc::new(Semaphore::new(concurrency));
        let consecutive_blocks = Arc::new(AtomicU32::new(0));
        let blocked_abort = Arc::new(AtomicBool::new(false));
        let mut join_set = JoinSet::new();

        for sc in shortcodes {
            if cancel_flag.load(Ordering::Relaxed) || blocked_abort.load(Ordering::Relaxed) {
                break;
            }
            let permit = match sem.clone().acquire_owned().await {
                Ok(p) => p,
                Err(_) => break,
            };
            if cancel_flag.load(Ordering::Relaxed) || blocked_abort.load(Ordering::Relaxed) {
                drop(permit);
                break;
            }
            let state_task = state_bg.clone();
            let target_task = target_bg.clone();
            let tid_task = tid.clone();
            let tuser_task = tuser.clone();
            let cancel_task = cancel_flag.clone();
            let blocks_task = consecutive_blocks.clone();
            let abort_task = blocked_abort.clone();

            join_set.spawn(async move {
                let _permit = permit;
                if cancel_task.load(Ordering::Relaxed) || abort_task.load(Ordering::Relaxed) {
                    return;
                }
                if let Ok(mut map) = batch_jobs().lock() {
                    if let Some(entry) = map.get_mut(&tid_task) {
                        entry.status.current_shortcode = Some(sc.clone());
                        entry.status.updated_at = Utc::now().to_rfc3339();
                    }
                }
                let mut hit_block = false;
                match run_single_post_comment_sync(&state_task, &target_task, &sc, limit_per_post).await {
                    Ok((stored, _, _, err_opt, _, _)) => {
                        if stored.is_empty() {
                            if let Some(ref em) = err_opt {
                                let low = em.to_ascii_lowercase();
                                if low.contains("rate limit")
                                    || low.contains("blocked anonymous")
                                    || low.contains("ip_guest_gate")
                                {
                                    hit_block = true;
                                }
                            }
                        }
                        if let Ok(mut map) = batch_jobs().lock() {
                            if let Some(entry) = map.get_mut(&tid_task) {
                                entry.status.processed_posts += 1;
                                if err_opt.is_some() && stored.is_empty() {
                                    entry.status.failed_posts += 1;
                                    entry.status.last_error = err_opt;
                                } else {
                                    entry.status.succeeded_posts += 1;
                                    entry.status.total_comments_collected += stored.len();
                                }
                                entry.status.updated_at = Utc::now().to_rfc3339();
                            }
                        }
                    }
                    Err(e) => {
                        hit_block = true;
                        if let Ok(mut map) = batch_jobs().lock() {
                            if let Some(entry) = map.get_mut(&tid_task) {
                                entry.status.processed_posts += 1;
                                entry.status.failed_posts += 1;
                                entry.status.last_error = Some(e);
                                entry.status.updated_at = Utc::now().to_rfc3339();
                            }
                        }
                    }
                }
                if hit_block {
                    let prev = blocks_task.fetch_add(1, Ordering::Relaxed) + 1;
                    if prev >= 3 && !abort_task.swap(true, Ordering::Relaxed) {
                        crate::api::dev_logs::push_dev_log(
                            "W",
                            "CommentsBatch",
                            &format!("Stopped batch comment archive for @{} after repeated Instagram guest/rate-limit blocks", tuser_task),
                        );
                    } else {
                        tokio::time::sleep(std::time::Duration::from_secs(3)).await;
                    }
                } else {
                    blocks_task.store(0, Ordering::Relaxed);
                    tokio::time::sleep(std::time::Duration::from_millis(600)).await;
                }
            });
        }

        while join_set.join_next().await.is_some() {}

        let was_cancelled = cancel_flag.load(Ordering::Relaxed);
        if let Ok(mut map) = batch_jobs().lock() {
            if let Some(entry) = map.get_mut(&tid) {
                entry.status.running = false;
                if was_cancelled {
                    entry.status.cancelled = true;
                }
                entry.status.current_shortcode = None;
                entry.status.updated_at = Utc::now().to_rfc3339();
            }
        }
        if was_cancelled {
            crate::api::dev_logs::push_dev_log("W", "CommentsBatch", &format!("Batch comment archive cancelled for @{}", tuser));
        } else {
            crate::api::dev_logs::push_dev_log("I", "CommentsBatch", &format!("Finished batch comment archive for @{}", tuser));
        }
    });

    (
        StatusCode::OK,
        Json(json!({ "status": "ok", "job": init_status })),
    )
}

pub async fn get_comment_archive_status(Path(target_id): Path<String>) -> impl IntoResponse {
    let status = batch_jobs()
        .lock()
        .ok()
        .and_then(|m| m.get(&target_id).map(|e| e.status.clone()))
        .unwrap_or(BatchArchiveStatus {
            target_id,
            running: false,
            cancelled: false,
            total_posts: 0,
            processed_posts: 0,
            succeeded_posts: 0,
            failed_posts: 0,
            total_comments_collected: 0,
            current_shortcode: None,
            last_error: None,
            updated_at: Utc::now().to_rfc3339(),
        });
    (StatusCode::OK, Json(json!({ "status": "ok", "job": status })))
}

pub async fn cancel_comment_archive(Path(target_id): Path<String>) -> impl IntoResponse {
    let mut found = false;
    if let Ok(mut map) = batch_jobs().lock() {
        if let Some(entry) = map.get_mut(&target_id) {
            entry.cancel_flag.store(true, Ordering::Relaxed);
            entry.status.cancelled = true;
            found = true;
        }
    }
    (
        StatusCode::OK,
        Json(json!({ "status": "ok", "cancelled": found })),
    )
}

pub async fn list_comment_trackers(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    match state.db.list_comment_trackers() {
        Ok(trackers) => (
            StatusCode::OK,
            Json(json!({ "status": "ok", "trackers": trackers })),
        ),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn add_comment_tracker(
    State(state): State<Arc<AppState>>,
    Json(payload): Json<AddCommentTrackerPayload>,
) -> impl IntoResponse {
    let username = payload.tracked_username.trim().trim_start_matches('@');
    if username.is_empty() {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "status": "error", "message": "tracked_username is required" })),
        );
    }
    match state.db.add_comment_tracker(
        payload.target_id.as_deref(),
        username,
        payload.note.as_deref().unwrap_or(""),
    ) {
        Ok(tracker) => (
            StatusCode::OK,
            Json(json!({ "status": "ok", "tracker": tracker })),
        ),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn delete_comment_tracker(
    State(state): State<Arc<AppState>>,
    Path(id): Path<i64>,
) -> impl IntoResponse {
    match state.db.delete_comment_tracker(id) {
        Ok(_) => (StatusCode::OK, Json(json!({ "status": "ok" }))),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "status": "error", "message": e.to_string() })),
        ),
    }
}

pub async fn toggle_comment_tracker(
    State(state): State<Arc<AppState>>,
    Path(id): Path<i64>,
    Json(payload): Json<ToggleCommentTrackerPayload>,
) -> impl IntoResponse {
    match state.db.set_comment_tracker_enabled(id, payload.enabled) {
        Ok(_) => (
            StatusCode::OK,
            Json(json!({ "status": "ok", "enabled": payload.enabled })),
        ),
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
            let mut out = String::from("id,parent_id,author,verified,likes,replies,created_at,is_deleted,deleted_at,media_key,media_type,media_url,text\n");
            for c in &comments {
                let esc = c.text.replace('"', "\"\"").replace('\n', " ");
                out.push_str(&format!(
                    "\"{}\",\"{}\",\"{}\",{},{},{},\"{}\",{},\"{}\",\"{}\",\"{}\",\"{}\",\"{}\"\n",
                    c.id,
                    c.parent_comment_id.as_deref().unwrap_or(""),
                    c.author_username,
                    c.is_verified,
                    c.like_count,
                    c.reply_count,
                    c.created_at,
                    c.is_deleted,
                    c.deleted_at.as_deref().unwrap_or(""),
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
                let deleted_tag = if c.is_deleted { " `[DELETED]`" } else { "" };
                let media_part = match c.media_url.as_deref() {
                    Some(u) if !u.is_empty() => format!(" ![GIF]({})", u),
                    _ => String::new(),
                };
                out.push_str(&format!(
                    "{}**@{}**{} ({} likes · {}): {}{}\n",
                    prefix, c.author_username, deleted_tag, c.like_count, c.created_at, c.text, media_part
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
                let deleted_tag = if c.is_deleted { " [DELETED]" } else { "" };
                let media_part = match c.media_url.as_deref() {
                    Some(u) if !u.is_empty() => format!(" [GIF: {}]", u),
                    _ => String::new(),
                };
                out.push_str(&format!(
                    "{}@{}{} [{} likes | {}]: {}{}\n",
                    indent, c.author_username, deleted_tag, c.like_count, c.created_at, c.text, media_part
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

const MAX_COMMENT_MEDIA_BYTES: usize = 20 * 1024 * 1024;

fn is_allowed_comment_media_url(raw: &str) -> bool {
    let Ok(parsed) = reqwest::Url::parse(raw.trim()) else {
        return false;
    };
    if parsed.scheme() != "https" {
        return false;
    }
    if !parsed.username().is_empty() || parsed.password().is_some() {
        return false;
    }
    let Some(host) = parsed.host_str() else {
        return false;
    };
    let host_lower = host.trim_end_matches('.').to_ascii_lowercase();
    if host_lower.is_empty()
        || host_lower == "localhost"
        || host_lower.ends_with(".local")
        || host_lower.ends_with(".internal")
        || host_lower.parse::<std::net::IpAddr>().is_ok()
    {
        return false;
    }
    const ALLOWED_SUFFIXES: [&str; 6] = [
        "instagram.com",
        "cdninstagram.com",
        "fbcdn.net",
        "fbsbx.com",
        "giphy.com",
        "tenor.com",
    ];
    ALLOWED_SUFFIXES
        .iter()
        .any(|sfx| host_lower == *sfx || host_lower.ends_with(&format!(".{}", sfx)))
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
        if let Some(full_path) = crate::vault::resolve_archive_path(rel_path) {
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
    }

    // 2. Cache miss -> validate remote URL against allowlist, then fetch ONCE
    if !is_allowed_comment_media_url(&asset.remote_url) {
        return Err(StatusCode::FORBIDDEN);
    }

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

    if !is_allowed_comment_media_url(resp.url().as_str()) {
        return Err(StatusCode::FORBIDDEN);
    }

    if !resp.status().is_success() {
        return Err(StatusCode::BAD_GATEWAY);
    }

    if resp
        .content_length()
        .is_some_and(|len| len > MAX_COMMENT_MEDIA_BYTES as u64)
    {
        return Err(StatusCode::PAYLOAD_TOO_LARGE);
    }

    let bytes = resp
        .bytes()
        .await
        .map_err(|_| StatusCode::BAD_GATEWAY)?
        .to_vec();
    if bytes.is_empty() {
        return Err(StatusCode::BAD_GATEWAY);
    }
    if bytes.len() > MAX_COMMENT_MEDIA_BYTES {
        return Err(StatusCode::PAYLOAD_TOO_LARGE);
    }

    let (ext, mime) = detect_media_format(&bytes, &asset.remote_url);
    let safe_key = sanitize_dedup_key(dedup_key);
    let rel_path = format!("_comment_media_cache/{}.{}", safe_key, ext);
    let cache_root = crate::vault::comment_cache_dir();
    crate::vault::ensure_private_dir(&cache_root);
    let full_path = cache_root.join(format!("{}.{}", safe_key, ext));
    if tokio::fs::write(&full_path, &bytes).await.is_ok() {
        if let Ok(evicted) = state
            .db
            .touch_comment_media_cache(dedup_key, &rel_path, bytes.len() as i64)
        {
            for old_rel in evicted {
                if let Some(old_path) = crate::vault::resolve_archive_path(&old_rel) {
                    let _ = tokio::fs::remove_file(old_path).await;
                }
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
