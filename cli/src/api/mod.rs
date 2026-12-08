pub mod dto;
pub mod ws;

use std::sync::{Arc, RwLock};
use std::time::Duration;

use futures_util::StreamExt;
use reqwest::{Client, Method, Response, StatusCode};
use serde::de::DeserializeOwned;
use serde_json::{json, Value};
use thiserror::Error;

use crate::auth_store;
use crate::config::normalize_host_url;
use dto::*;

#[derive(Debug, Error)]
pub enum ApiError {
    #[error("Background service unreachable at {0}")]
    Offline(String),
    #[error("Dashboard is locked")]
    AuthRequired,
    #[error("Too many attempts. Wait 60 seconds.")]
    RateLimited,
    #[error("{0}")]
    NotFound(String),
    #[error("{0}")]
    Conflict(String),
    #[error("{0}")]
    BadRequest(String),
    #[error("{0}")]
    Server(String),
    #[error("Network error: {0}")]
    Transport(String),
}

impl ApiError {
    pub fn exit_code(&self) -> i32 {
        match self {
            Self::Offline(_) => 4,
            Self::AuthRequired | Self::RateLimited => 3,
            Self::NotFound(_) | Self::Conflict(_) => 5,
            Self::BadRequest(_) => 2,
            Self::Server(_) | Self::Transport(_) => 1,
        }
    }
}

#[derive(Clone)]
pub struct ApiClient {
    base_url: String,
    http: Client,
    token: Arc<RwLock<Option<String>>>,
}

impl ApiClient {
    pub fn new(host: &str) -> Self {
        let base_url = normalize_host_url(host);
        let initial_token = auth_store::load_token_for_host(&base_url);
        let http = Client::builder()
            .connect_timeout(Duration::from_secs(4))
            .timeout(Duration::from_secs(90))
            .user_agent(concat!("InstaLogger-CLI/", env!("CARGO_PKG_VERSION")))
            .build()
            .expect("reqwest client");
        Self {
            base_url,
            http,
            token: Arc::new(RwLock::new(initial_token)),
        }
    }

    pub fn base_url(&self) -> &str {
        &self.base_url
    }

    pub fn current_token(&self) -> Option<String> {
        self.token.read().ok().and_then(|g| g.clone())
    }

    pub fn set_token(&self, tok: Option<String>) {
        if let Ok(mut g) = self.token.write() {
            *g = tok;
        }
    }

    fn url(&self, path: &str) -> String {
        if path.starts_with('/') {
            format!("{}{}", self.base_url, path)
        } else {
            format!("{}/{}", self.base_url, path)
        }
    }

    async fn send_raw(
        &self,
        method: Method,
        path: &str,
        body: Option<Value>,
        query: &[(&str, String)],
    ) -> Result<Response, ApiError> {
        let method_str = method.to_string();
        let mut req = self.http.request(method, self.url(path));
        if !query.is_empty() {
            req = req.query(query);
        }
        if let Some(tok) = self.current_token() {
            req = req.header("x-auth-token", tok);
        }
        if let Some(b) = body {
            req = req.json(&b);
        }
        let resp = req.send().await.map_err(|e| {
            if e.is_connect() {
                ApiError::Offline(self.base_url.clone())
            } else {
                ApiError::Transport(e.to_string())
            }
        })?;
        self.check_status(resp, &method_str, path).await
    }

    async fn check_status(
        &self,
        resp: Response,
        method: &str,
        path: &str,
    ) -> Result<Response, ApiError> {
        let status = resp.status();
        if status.is_success() {
            return Ok(resp);
        }
        let body_text = resp.text().await.unwrap_or_default();
        let parsed_msg = serde_json::from_str::<Value>(&body_text)
            .ok()
            .and_then(|v| {
                v.get("message")
                    .or_else(|| v.get("error"))
                    .and_then(|m| m.as_str())
                    .map(|s| s.to_string())
            })
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| {
                if status == StatusCode::METHOD_NOT_ALLOWED {
                    format!(
                        "HTTP 405 on {} {} (backend daemon outdated — run: instalogger daemon restart)",
                        method, path
                    )
                } else {
                    format!("HTTP {} ({} {})", status.as_u16(), method, path)
                }
            });

        Err(match status {
            StatusCode::UNAUTHORIZED => ApiError::AuthRequired,
            StatusCode::TOO_MANY_REQUESTS => ApiError::RateLimited,
            StatusCode::NOT_FOUND => ApiError::NotFound(parsed_msg),
            StatusCode::CONFLICT => ApiError::Conflict(parsed_msg),
            StatusCode::BAD_REQUEST | StatusCode::PAYLOAD_TOO_LARGE => {
                ApiError::BadRequest(parsed_msg)
            }
            _ => ApiError::Server(parsed_msg),
        })
    }

    async fn req_json<T: DeserializeOwned>(
        &self,
        method: Method,
        path: &str,
        body: Option<Value>,
        query: &[(&str, String)],
    ) -> Result<T, ApiError> {
        let resp = self.send_raw(method, path, body, query).await?;
        resp.json::<T>()
            .await
            .map_err(|e| ApiError::Server(format!("Invalid response format: {}", e)))
    }

    async fn req_value(
        &self,
        method: Method,
        path: &str,
        body: Option<Value>,
        query: &[(&str, String)],
    ) -> Result<Value, ApiError> {
        self.req_json(method, path, body, query).await
    }

    // ─── Health & Auth ───────────────────────────────────────────────

    pub async fn health(&self) -> Result<HealthResponse, ApiError> {
        self.req_json(Method::GET, "/api/health", None, &[]).await
    }

    pub async fn auth_status(&self) -> Result<AuthStatus, ApiError> {
        self.req_json(Method::GET, "/api/auth/status", None, &[])
            .await
    }

    pub async fn auth_unlock(&self, pin: &str) -> Result<AuthUnlockResponse, ApiError> {
        let resp: AuthUnlockResponse = self
            .req_json(Method::POST, "/api/auth/unlock", Some(json!({ "pin": pin })), &[])
            .await?;
        if let Some(ref tok) = resp.token {
            self.set_token(Some(tok.clone()));
            let _ = auth_store::save_token_for_host(&self.base_url, tok);
        }
        Ok(resp)
    }

    pub async fn auth_lock(&self) -> Result<Value, ApiError> {
        let res = self.req_value(Method::POST, "/api/auth/lock", None, &[]).await;
        self.set_token(None);
        let _ = auth_store::remove_token_for_host(&self.base_url);
        res
    }

    pub async fn auth_setup(
        &self,
        pin: &str,
        current_pin: Option<&str>,
        timeout_minutes: Option<i64>,
        lock_immediately: bool,
    ) -> Result<AuthUnlockResponse, ApiError> {
        let payload = json!({
            "pin": pin,
            "current_pin": current_pin,
            "timeout_minutes": timeout_minutes,
            "lock_immediately": lock_immediately,
        });
        let resp: AuthUnlockResponse = self
            .req_json(Method::POST, "/api/auth/setup", Some(payload), &[])
            .await?;
        if let Some(ref tok) = resp.token {
            self.set_token(Some(tok.clone()));
            let _ = auth_store::save_token_for_host(&self.base_url, tok);
        } else if lock_immediately {
            self.set_token(None);
            let _ = auth_store::remove_token_for_host(&self.base_url);
        }
        Ok(resp)
    }

    pub async fn auth_disable(&self, current_pin: &str) -> Result<Value, ApiError> {
        let res = self
            .req_value(
                Method::POST,
                "/api/auth/disable",
                Some(json!({ "current_pin": current_pin })),
                &[],
            )
            .await?;
        self.set_token(None);
        let _ = auth_store::remove_token_for_host(&self.base_url);
        Ok(res)
    }

    pub async fn auth_timeout(&self, timeout_minutes: i64) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            "/api/auth/timeout",
            Some(json!({ "timeout_minutes": timeout_minutes })),
            &[],
        )
        .await
    }

    /// Tries env PIN (`INSTALOGGER_PIN_FILE` / `INSTALOGGER_PIN`) silently if configured.
    pub async fn try_env_auto_unlock(&self) -> bool {
        if let Some(pin) = auth_store::read_env_pin_if_available() {
            if self.auth_unlock(&pin).await.is_ok() {
                return true;
            }
        }
        false
    }

    // ─── Targets (Profiles) ──────────────────────────────────────────

    pub async fn list_targets(&self) -> Result<Vec<Target>, ApiError> {
        let v = self.req_value(Method::GET, "/api/targets", None, &[]).await?;
        let arr = v.get("targets").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn resolve_target(&self, user_or_id: &str) -> Result<Target, ApiError> {
        let clean = user_or_id.trim().trim_start_matches('@');
        if clean.is_empty() {
            return Err(ApiError::BadRequest("Profile name is required".into()));
        }
        let path = format!("/api/targets/{}", clean);
        let v = self.req_value(Method::GET, &path, None, &[]).await?;
        let t = v.get("target").cloned().ok_or_else(|| {
            ApiError::NotFound(format!("Profile @{} not found", clean))
        })?;
        serde_json::from_value(t).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn add_target(&self, username: &str, turbo: bool) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            "/api/targets",
            Some(json!({
                "username": username.trim().trim_start_matches('@'),
                "turbo": turbo
            })),
            &[],
        )
        .await
    }

    pub async fn delete_target(&self, id: &str) -> Result<Value, ApiError> {
        self.req_value(Method::DELETE, &format!("/api/targets/{}", id), None, &[])
            .await
    }

    pub async fn check_target_now(&self, id: &str) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/check-now", id),
            None,
            &[],
        )
        .await
    }

    pub async fn sync_target_media(&self, id: &str) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/sync-media", id),
            None,
            &[],
        )
        .await
    }

    pub async fn set_target_status(&self, id: &str, status: &str) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/status", id),
            Some(json!({ "status": status })),
            &[],
        )
        .await
    }

    pub async fn set_target_turbo(&self, id: &str, turbo: bool) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/turbo", id),
            Some(json!({ "turbo": turbo })),
            &[],
        )
        .await
    }

    pub async fn set_target_interval(&self, id: &str, seconds: i64) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/interval", id),
            Some(json!({ "check_interval_seconds": seconds })),
            &[],
        )
        .await
    }

    pub async fn set_target_policies(
        &self,
        id: &str,
        session_policy: Option<&str>,
        api_gateway_policy: Option<&str>,
    ) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/policies", id),
            Some(json!({
                "session_policy": session_policy,
                "api_gateway_policy": api_gateway_policy,
            })),
            &[],
        )
        .await
    }

    pub async fn get_target_pool(&self, id: &str) -> Result<TargetPoolConfig, ApiError> {
        let v = self
            .req_value(Method::GET, &format!("/api/targets/{}/pool", id), None, &[])
            .await?;
        let p = v.get("pool").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(p).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn update_target_pool(&self, id: &str, payload: Value) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/pool", id),
            Some(payload),
            &[],
        )
        .await
    }

    pub async fn flush_target_pool(&self, id: &str) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/pool/flush", id),
            None,
            &[],
        )
        .await
    }

    pub async fn get_target_history(
        &self,
        id: &str,
        range: &str,
    ) -> Result<Vec<FollowerHistoryPoint>, ApiError> {
        let v = self
            .req_value(
                Method::GET,
                &format!("/api/targets/{}/history", id),
                None,
                &[("range", range.to_string())],
            )
            .await?;
        let arr = v.get("history").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn get_target_logs(&self, id: &str) -> Result<Vec<ChangeLog>, ApiError> {
        let v = self
            .req_value(Method::GET, &format!("/api/targets/{}/logs", id), None, &[])
            .await?;
        let arr = v.get("logs").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn get_target_avatars(&self, id: &str) -> Result<Vec<String>, ApiError> {
        let v = self
            .req_value(
                Method::GET,
                &format!("/api/targets/{}/avatars", id),
                None,
                &[],
            )
            .await?;
        let arr = v.get("avatars").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn delete_target_avatar(&self, id: &str, filename: &str) -> Result<Value, ApiError> {
        self.req_value(
            Method::DELETE,
            &format!("/api/targets/{}/avatars/{}", id, filename),
            None,
            &[],
        )
        .await
    }

    pub async fn list_target_media(
        &self,
        id: &str,
        media_type: Option<&str>,
    ) -> Result<Vec<ArchivedMedia>, ApiError> {
        let mut q = Vec::new();
        if let Some(mt) = media_type {
            if !mt.is_empty() && mt != "all" {
                q.push(("type", mt.to_string()));
            }
        }
        let v = self
            .req_value(Method::GET, &format!("/api/targets/{}/media", id), None, &q)
            .await?;
        let arr = v.get("items").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn list_media_assets(
        &self,
        target_id: &str,
        media_id: &str,
    ) -> Result<Vec<MediaAsset>, ApiError> {
        let v = self
            .req_value(
                Method::GET,
                &format!("/api/targets/{}/media/{}/assets", target_id, media_id),
                None,
                &[],
            )
            .await?;
        let arr = v.get("assets").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn delete_media_item(
        &self,
        target_id: &str,
        media_id: &str,
    ) -> Result<Value, ApiError> {
        self.req_value(
            Method::DELETE,
            &format!("/api/targets/{}/media/{}", target_id, media_id),
            None,
            &[],
        )
        .await
    }

    pub async fn download_archive_bytes(&self, rel_path: &str) -> Result<Vec<u8>, ApiError> {
        let trimmed = rel_path.trim().trim_start_matches('/');
        let path = if trimmed.starts_with("archives/") {
            format!("/{}", trimmed)
        } else {
            format!("/archives/{}", trimmed)
        };
        let resp = self.send_raw(Method::GET, &path, None, &[]).await?;
        resp.bytes()
            .await
            .map(|b| b.to_vec())
            .map_err(|e| ApiError::Transport(e.to_string()))
    }

    // ─── Downloads ───────────────────────────────────────────────────

    pub async fn list_downloads(&self) -> Result<DownloadsSnapshot, ApiError> {
        self.req_json(Method::GET, "/api/downloads", None, &[]).await
    }

    pub async fn download_action(&self, path: &str) -> Result<Value, ApiError> {
        self.req_value(Method::POST, path, None, &[]).await
    }

    // ─── Notifications & Rules ───────────────────────────────────────

    pub async fn list_notifications(&self) -> Result<NotificationsResponse, ApiError> {
        self.req_json(Method::GET, "/api/notifications", None, &[])
            .await
    }

    pub async fn mark_all_notifications_read(&self) -> Result<Value, ApiError> {
        self.req_value(Method::POST, "/api/notifications/read-all", None, &[])
            .await
    }

    pub async fn mark_notification_read(&self, id: i64) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/notifications/{}/read", id),
            None,
            &[],
        )
        .await
    }

    pub async fn delete_notification(&self, id: i64) -> Result<Value, ApiError> {
        self.req_value(
            Method::DELETE,
            &format!("/api/notifications/{}", id),
            None,
            &[],
        )
        .await
    }

    pub async fn clear_notifications(&self) -> Result<Value, ApiError> {
        self.req_value(Method::DELETE, "/api/notifications", None, &[])
            .await
    }

    pub async fn list_notification_rules(&self) -> Result<Vec<NotificationRule>, ApiError> {
        let v = self
            .req_value(Method::GET, "/api/notification-rules", None, &[])
            .await?;
        let arr = v.get("rules").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn upsert_notification_rule(
        &self,
        rule: &NotificationRule,
    ) -> Result<Value, ApiError> {
        let body = serde_json::to_value(rule).map_err(|e| ApiError::Server(e.to_string()))?;
        self.req_value(Method::POST, "/api/notification-rules", Some(body), &[])
            .await
    }

    // ─── Followers & Audits ──────────────────────────────────────────

    pub async fn get_relationships(&self, id: &str) -> Result<RelationshipsResponse, ApiError> {
        self.req_json(
            Method::GET,
            &format!("/api/targets/{}/relationships", id),
            None,
            &[],
        )
        .await
    }

    pub async fn sync_relationships(&self, id: &str) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/sync-relationships", id),
            None,
            &[],
        )
        .await
    }

    // ─── Comments & Trackers ─────────────────────────────────────────

    pub async fn list_target_comments(
        &self,
        target_id: &str,
        limit: Option<usize>,
    ) -> Result<Vec<PostComment>, ApiError> {
        let mut q = Vec::new();
        if let Some(lim) = limit {
            q.push(("limit", lim.to_string()));
        }
        let v = self
            .req_value(
                Method::GET,
                &format!("/api/targets/{}/comments", target_id),
                None,
                &q,
            )
            .await?;
        let arr = v.get("comments").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn list_post_comments(
        &self,
        target_id: &str,
        shortcode: &str,
    ) -> Result<Vec<PostComment>, ApiError> {
        let v = self
            .req_value(
                Method::GET,
                &format!("/api/targets/{}/posts/{}/comments", target_id, shortcode),
                None,
                &[],
            )
            .await?;
        let arr = v.get("comments").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn sync_post_comments(
        &self,
        target_id: &str,
        shortcode: &str,
        limit: Option<usize>,
    ) -> Result<Value, ApiError> {
        let mut q = Vec::new();
        if let Some(lim) = limit {
            q.push(("limit", lim.to_string()));
        }
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/posts/{}/comments/sync", target_id, shortcode),
            None,
            &q,
        )
        .await
    }

    pub async fn export_post_comments(
        &self,
        target_id: &str,
        shortcode: &str,
        format: &str,
    ) -> Result<String, ApiError> {
        let resp = self
            .send_raw(
                Method::GET,
                &format!(
                    "/api/targets/{}/posts/{}/comments/export",
                    target_id, shortcode
                ),
                None,
                &[("format", format.to_string())],
            )
            .await?;
        resp.text()
            .await
            .map_err(|e| ApiError::Transport(e.to_string()))
    }

    pub async fn archive_all_comments(
        &self,
        target_id: &str,
        limit_per_post: Option<usize>,
        max_posts: Option<usize>,
    ) -> Result<BatchArchiveStatus, ApiError> {
        let v = self
            .req_value(
                Method::POST,
                &format!("/api/targets/{}/comments/archive-all", target_id),
                Some(json!({
                    "limit_per_post": limit_per_post,
                    "max_posts": max_posts
                })),
                &[],
            )
            .await?;
        let job = v.get("job").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(job).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn comment_archive_status(
        &self,
        target_id: &str,
    ) -> Result<BatchArchiveStatus, ApiError> {
        let v = self
            .req_value(
                Method::GET,
                &format!("/api/targets/{}/comments/archive-status", target_id),
                None,
                &[],
            )
            .await?;
        let job = v.get("job").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(job).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn cancel_comment_archive(&self, target_id: &str) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/comments/archive-cancel", target_id),
            None,
            &[],
        )
        .await
    }

    pub async fn list_comment_trackers(&self) -> Result<Vec<CommentTracker>, ApiError> {
        let v = self
            .req_value(Method::GET, "/api/comment-trackers", None, &[])
            .await?;
        let arr = v.get("trackers").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn add_comment_tracker(
        &self,
        tracked_username: &str,
        target_id: Option<&str>,
        note: Option<&str>,
    ) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            "/api/comment-trackers",
            Some(json!({
                "tracked_username": tracked_username.trim().trim_start_matches('@'),
                "target_id": target_id,
                "note": note.unwrap_or("")
            })),
            &[],
        )
        .await
    }

    pub async fn toggle_comment_tracker(&self, id: i64, enabled: bool) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/comment-trackers/{}/toggle", id),
            Some(json!({ "enabled": enabled })),
            &[],
        )
        .await
    }

    pub async fn delete_comment_tracker(&self, id: i64) -> Result<Value, ApiError> {
        self.req_value(
            Method::DELETE,
            &format!("/api/comment-trackers/{}", id),
            None,
            &[],
        )
        .await
    }

    // ─── Reposts ─────────────────────────────────────────────────────

    pub async fn list_reposts(&self, target_id: &str) -> Result<Vec<EnrichedRepostItem>, ApiError> {
        let v = self
            .req_value(
                Method::GET,
                &format!("/api/targets/{}/reposts", target_id),
                None,
                &[],
            )
            .await?;
        let arr = v.get("reposts").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn sync_reposts(&self, target_id: &str) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/reposts/sync", target_id),
            None,
            &[],
        )
        .await
    }

    pub async fn open_repost(&self, target_id: &str, repost_id: &str) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            &format!("/api/targets/{}/reposts/{}/open", target_id, repost_id),
            None,
            &[],
        )
        .await
    }

    pub async fn repost_cache_stats(&self) -> Result<RepostCacheStats, ApiError> {
        self.req_json(Method::GET, "/api/reposts/cache", None, &[])
            .await
    }

    pub async fn clear_repost_cache(&self) -> Result<Value, ApiError> {
        self.req_value(Method::POST, "/api/reposts/cache/clear", None, &[])
            .await
    }

    // ─── Cloud API Gateway ───────────────────────────────────────────

    pub async fn get_gateway(&self) -> Result<GatewaySnapshot, ApiError> {
        let v = self.req_value(Method::GET, "/api/gateway", None, &[]).await?;
        let gw = v.get("gateway").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(gw).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn update_gateway(&self, payload: Value) -> Result<GatewaySnapshot, ApiError> {
        let v = self
            .req_value(Method::POST, "/api/gateway", Some(payload), &[])
            .await?;
        let gw = v.get("gateway").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(gw).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn test_gateway(
        &self,
        probe_username: Option<&str>,
        key_id: Option<&str>,
    ) -> Result<(GatewayTestResult, GatewaySnapshot), ApiError> {
        let v = self
            .req_value(
                Method::POST,
                "/api/gateway/test",
                Some(json!({
                    "probe_username": probe_username,
                    "key_id": key_id
                })),
                &[],
            )
            .await?;
        let res: GatewayTestResult = serde_json::from_value(
            v.get("result").cloned().unwrap_or_else(|| json!({})),
        )
        .unwrap_or_default();
        let gw: GatewaySnapshot = serde_json::from_value(
            v.get("gateway").cloned().unwrap_or_else(|| json!({})),
        )
        .unwrap_or_default();
        Ok((res, gw))
    }

    // ─── Storage & Providers ─────────────────────────────────────────

    pub async fn get_storage(&self) -> Result<StorageOverview, ApiError> {
        self.req_json(Method::GET, "/api/storage", None, &[]).await
    }

    pub async fn cleanup_storage(
        &self,
        scope: &str,
        target_id: Option<&str>,
    ) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            "/api/storage/cleanup",
            Some(json!({ "scope": scope, "target_id": target_id })),
            &[],
        )
        .await
    }

    pub async fn export_target_zip<F>(
        &self,
        target_id: &str,
        dest: &std::path::Path,
        mut on_progress: F,
    ) -> Result<u64, ApiError>
    where
        F: FnMut(u64, Option<u64>),
    {
        let resp = self
            .send_raw(
                Method::GET,
                &format!("/api/storage/export/{}", target_id),
                None,
                &[],
            )
            .await?;
        let total = resp.content_length();
        let mut stream = resp.bytes_stream();
        let mut file = tokio::fs::File::create(dest)
            .await
            .map_err(|e| ApiError::Server(format!("Could not create {:?}: {}", dest, e)))?;
        let mut written: u64 = 0;
        while let Some(chunk) = stream.next().await {
            let bytes = chunk.map_err(|e| ApiError::Transport(e.to_string()))?;
            tokio::io::AsyncWriteExt::write_all(&mut file, &bytes)
                .await
                .map_err(|e| ApiError::Server(e.to_string()))?;
            written += bytes.len() as u64;
            on_progress(written, total);
        }
        Ok(written)
    }

    pub async fn list_providers(&self) -> Result<Vec<ProviderHealth>, ApiError> {
        let v = self
            .req_value(Method::GET, "/api/providers/health", None, &[])
            .await?;
        let arr = v.get("providers").cloned().unwrap_or_else(|| json!([]));
        serde_json::from_value(arr).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn reset_providers(&self) -> Result<Value, ApiError> {
        self.req_value(Method::POST, "/api/providers/health/reset", None, &[])
            .await
    }

    // ─── Settings & Session ──────────────────────────────────────────

    pub async fn get_settings(&self) -> Result<SettingsSnapshot, ApiError> {
        let v = self
            .req_value(Method::GET, "/api/settings", None, &[])
            .await?;
        let s = v.get("settings").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(s).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn update_settings(&self, payload: Value) -> Result<Value, ApiError> {
        self.req_value(Method::POST, "/api/settings", Some(payload), &[])
            .await
    }

    pub async fn export_session_cookie(&self) -> Result<String, ApiError> {
        let v = self
            .req_value(Method::GET, "/api/settings/session-export", None, &[])
            .await?;
        Ok(v.get("cookie")
            .and_then(|c| c.as_str())
            .unwrap_or("")
            .to_string())
    }

    // ─── Backup ──────────────────────────────────────────────────────

    pub async fn export_backup(
        &self,
        format: &str,
        scope: &str,
        include_secrets: bool,
        language: &str,
        theme_mode: &str,
    ) -> Result<String, ApiError> {
        let resp = self
            .send_raw(
                Method::GET,
                "/api/backup/export",
                None,
                &[
                    ("format", format.to_string()),
                    ("scope", scope.to_string()),
                    ("include_secrets", include_secrets.to_string()),
                    ("language", language.to_string()),
                    ("theme_mode", theme_mode.to_string()),
                ],
            )
            .await?;
        resp.text()
            .await
            .map_err(|e| ApiError::Transport(e.to_string()))
    }

    pub async fn import_backup(
        &self,
        format: &str,
        content: &str,
        import_targets: bool,
        import_settings: bool,
        import_notification_rules: bool,
        conflict_mode: &str,
        include_secrets: bool,
    ) -> Result<BackupImportReport, ApiError> {
        self.req_json(
            Method::POST,
            "/api/backup/import",
            Some(json!({
                "format": format,
                "content": content,
                "options": {
                    "import_targets": import_targets,
                    "import_settings": import_settings,
                    "import_notification_rules": import_notification_rules,
                    "conflict_mode": conflict_mode,
                    "include_secrets": include_secrets
                }
            })),
            &[],
        )
        .await
    }

    // ─── Dev Logs & Updates ──────────────────────────────────────────

    pub async fn get_dev_logs(
        &self,
        level: Option<&str>,
        tag: Option<&str>,
        q: Option<&str>,
        limit: Option<usize>,
    ) -> Result<DevLogsResponse, ApiError> {
        self.get_dev_logs_filtered(level, tag, q, limit, None, false)
            .await
    }

    pub async fn get_dev_logs_filtered(
        &self,
        level: Option<&str>,
        tag: Option<&str>,
        q: Option<&str>,
        limit: Option<usize>,
        category: Option<&str>,
        problems: bool,
    ) -> Result<DevLogsResponse, ApiError> {
        let mut query = Vec::new();
        if let Some(l) = level {
            if !l.is_empty() && !l.eq_ignore_ascii_case("all") {
                query.push(("level", l.to_string()));
            }
        }
        if let Some(t) = tag {
            if !t.is_empty() && !t.eq_ignore_ascii_case("all") {
                query.push(("tag", t.to_string()));
            }
        }
        if let Some(s) = q {
            if !s.is_empty() {
                query.push(("q", s.to_string()));
            }
        }
        if let Some(lim) = limit {
            query.push(("limit", lim.to_string()));
        }
        if let Some(cat) = category {
            if !cat.is_empty() && !cat.eq_ignore_ascii_case("all") {
                query.push(("category", cat.to_string()));
            }
        }
        if problems {
            query.push(("problems", "true".to_string()));
        }
        self.req_json(Method::GET, "/api/dev-logs", None, &query)
            .await
    }

    pub async fn update_dev_logs_config(
        &self,
        max_entries: Option<usize>,
        min_level: Option<&str>,
    ) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            "/api/dev-logs/config",
            Some(json!({
                "max_entries": max_entries,
                "min_level": min_level
            })),
            &[],
        )
        .await
    }

    pub async fn export_dev_logs(
        &self,
        format: &str,
        level: Option<&str>,
        tag: Option<&str>,
        q: Option<&str>,
    ) -> Result<String, ApiError> {
        self.export_dev_logs_filtered(format, level, tag, q, None, false)
            .await
    }

    pub async fn export_dev_logs_filtered(
        &self,
        format: &str,
        level: Option<&str>,
        tag: Option<&str>,
        q: Option<&str>,
        category: Option<&str>,
        problems: bool,
    ) -> Result<String, ApiError> {
        let mut query = vec![("format", format.to_string())];
        if let Some(l) = level {
            query.push(("level", l.to_string()));
        }
        if let Some(t) = tag {
            query.push(("tag", t.to_string()));
        }
        if let Some(s) = q {
            query.push(("q", s.to_string()));
        }
        if let Some(cat) = category {
            if !cat.is_empty() && !cat.eq_ignore_ascii_case("all") {
                query.push(("category", cat.to_string()));
            }
        }
        if problems {
            query.push(("problems", "true".to_string()));
        }
        let resp = self
            .send_raw(Method::GET, "/api/dev-logs/export", None, &query)
            .await?;
        resp.text()
            .await
            .map_err(|e| ApiError::Transport(e.to_string()))
    }

    pub async fn clear_dev_logs(&self) -> Result<Value, ApiError> {
        self.req_value(Method::DELETE, "/api/dev-logs", None, &[])
            .await
    }

    pub async fn check_updates(&self, force: bool) -> Result<UpdateCheckInfo, ApiError> {
        let q = if force {
            vec![("force", "true".to_string())]
        } else {
            Vec::new()
        };
        self.req_json(Method::GET, "/api/system/update-check", None, &q)
            .await
    }

    // ─── Network Shield ──────────────────────────────────────────────

    pub async fn get_network_status(&self) -> Result<NetworkShieldStatus, ApiError> {
        self.req_json(Method::GET, "/api/network/status", None, &[])
            .await
    }

    pub async fn update_network_config(
        &self,
        cfg: &NetworkShieldConfig,
    ) -> Result<NetworkShieldStatus, ApiError> {
        let body = serde_json::to_value(cfg).map_err(|e| ApiError::Server(e.to_string()))?;
        let v = self
            .req_value(Method::POST, "/api/network/config", Some(body), &[])
            .await?;
        let st = v.get("status").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(st).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn rotate_network_ip(&self) -> Result<(RouteProbeResult, NetworkShieldStatus), ApiError> {
        let v = self
            .req_value(Method::POST, "/api/network/rotate", None, &[])
            .await?;
        let probe: RouteProbeResult = serde_json::from_value(
            v.get("probe").cloned().unwrap_or_else(|| json!({})),
        )
        .unwrap_or_default();
        let st: NetworkShieldStatus = serde_json::from_value(
            v.get("status").cloned().unwrap_or_else(|| json!({})),
        )
        .unwrap_or_default();
        Ok((probe, st))
    }

    pub async fn test_network_route(&self) -> Result<(RouteProbeResult, NetworkShieldStatus), ApiError> {
        let v = self
            .req_value(Method::POST, "/api/network/test", None, &[])
            .await?;
        let probe: RouteProbeResult = serde_json::from_value(
            v.get("probe").cloned().unwrap_or_else(|| json!({})),
        )
        .unwrap_or_default();
        let st: NetworkShieldStatus = serde_json::from_value(
            v.get("status").cloned().unwrap_or_else(|| json!({})),
        )
        .unwrap_or_default();
        Ok((probe, st))
    }

    pub async fn add_network_proxies(&self, input: &str) -> Result<Value, ApiError> {
        self.req_value(
            Method::POST,
            "/api/network/proxies",
            Some(json!({ "input": input })),
            &[],
        )
        .await
    }

    pub async fn toggle_network_proxy(&self, id: &str) -> Result<NetworkShieldStatus, ApiError> {
        let v = self
            .req_value(
                Method::POST,
                &format!("/api/network/proxies/{}/toggle", id),
                None,
                &[],
            )
            .await?;
        let st = v.get("status").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(st).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn select_network_proxy(&self, id: &str) -> Result<NetworkShieldStatus, ApiError> {
        let v = self
            .req_value(
                Method::POST,
                &format!("/api/network/proxies/{}/select", id),
                None,
                &[],
            )
            .await?;
        let st = v.get("status").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(st).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn test_network_proxy(
        &self,
        id: &str,
    ) -> Result<(RouteProbeResult, NetworkShieldStatus), ApiError> {
        let v = self
            .req_value(
                Method::POST,
                &format!("/api/network/proxies/{}/test", id),
                None,
                &[],
            )
            .await?;
        let probe: RouteProbeResult = serde_json::from_value(
            v.get("probe").cloned().unwrap_or_else(|| json!({})),
        )
        .unwrap_or_default();
        let st: NetworkShieldStatus = serde_json::from_value(
            v.get("status").cloned().unwrap_or_else(|| json!({})),
        )
        .unwrap_or_default();
        Ok((probe, st))
    }

    pub async fn delete_network_proxy(&self, id: &str) -> Result<NetworkShieldStatus, ApiError> {
        let v = self
            .req_value(
                Method::DELETE,
                &format!("/api/network/proxies/{}", id),
                None,
                &[],
            )
            .await?;
        let st = v.get("status").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(st).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn start_network_tor(&self) -> Result<NetworkShieldStatus, ApiError> {
        let v = self
            .req_value(Method::POST, "/api/network/tor/start", None, &[])
            .await?;
        let st = v.get("status").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(st).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn stop_network_tor(&self) -> Result<NetworkShieldStatus, ApiError> {
        let v = self
            .req_value(Method::POST, "/api/network/tor/stop", None, &[])
            .await?;
        let st = v.get("status").cloned().unwrap_or_else(|| json!({}));
        serde_json::from_value(st).map_err(|e| ApiError::Server(e.to_string()))
    }
}
