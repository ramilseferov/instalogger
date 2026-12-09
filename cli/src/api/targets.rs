use reqwest::Method;
use serde_json::{json, Value};

use super::dto::{
    ActivityHeatmapData, ArchivedMedia, BatchArchiveStatus, ChangeLog, CommentTracker,
    EnrichedRepostItem, FollowerHistoryPoint, MediaAsset, PostComment, RelationshipsResponse,
    RepostCacheStats, Target, TargetAboutResponse, TargetPoolConfig,
};
use super::{ApiClient, ApiError};

impl ApiClient {
    pub async fn list_targets(&self) -> Result<Vec<Target>, ApiError> {
        self.req_array_field(Method::GET, "/api/targets", &[], "targets")
            .await
    }

    pub async fn resolve_target(&self, user_or_id: &str) -> Result<Target, ApiError> {
        let clean = user_or_id.trim().trim_start_matches('@');
        if clean.is_empty() {
            return Err(ApiError::BadRequest("Profile name is required".into()));
        }
        let v = self
            .req_value(Method::GET, &format!("/api/targets/{}", clean), None, &[])
            .await?;
        let t = v
            .get("target")
            .cloned()
            .ok_or_else(|| ApiError::NotFound(format!("Profile @{} not found", clean)))?;
        serde_json::from_value(t).map_err(|e| ApiError::Server(e.to_string()))
    }

    pub async fn get_target_about(
        &self,
        id_or_username: &str,
        refresh: bool,
    ) -> Result<TargetAboutResponse, ApiError> {
        let clean = id_or_username.trim().trim_start_matches('@');
        let mut q = Vec::new();
        if refresh {
            q.push(("refresh", "1".to_string()));
        }
        self.req_json(
            Method::GET,
            &format!("/api/targets/{}/about", clean),
            None,
            &q,
        )
        .await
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
        self.req_object_field(
            Method::GET,
            &format!("/api/targets/{}/pool", id),
            None,
            &[],
            "pool",
        )
        .await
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
        self.req_array_field(
            Method::GET,
            &format!("/api/targets/{}/history", id),
            &[("range", range.to_string())],
            "history",
        )
        .await
    }

    pub async fn get_target_activity_heatmap(
        &self,
        id: &str,
        range: &str,
        category: &str,
        tz_offset: i32,
    ) -> Result<ActivityHeatmapData, ApiError> {
        self.req_object_field(
            Method::GET,
            &format!("/api/targets/{}/activity-heatmap", id),
            None,
            &[
                ("range", range.to_string()),
                ("category", category.to_string()),
                ("tz_offset", tz_offset.to_string()),
            ],
            "heatmap",
        )
        .await
    }

    pub async fn get_target_logs(&self, id: &str) -> Result<Vec<ChangeLog>, ApiError> {
        self.req_array_field(
            Method::GET,
            &format!("/api/targets/{}/logs", id),
            &[],
            "logs",
        )
        .await
    }

    pub async fn get_target_avatars(&self, id: &str) -> Result<Vec<String>, ApiError> {
        self.req_array_field(
            Method::GET,
            &format!("/api/targets/{}/avatars", id),
            &[],
            "avatars",
        )
        .await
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
        self.req_array_field(
            Method::GET,
            &format!("/api/targets/{}/media", id),
            &q,
            "items",
        )
        .await
    }

    pub async fn list_media_assets(
        &self,
        target_id: &str,
        media_id: &str,
    ) -> Result<Vec<MediaAsset>, ApiError> {
        self.req_array_field(
            Method::GET,
            &format!("/api/targets/{}/media/{}/assets", target_id, media_id),
            &[],
            "assets",
        )
        .await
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

    pub async fn download_media_asset_bytes(
        &self,
        target_id: &str,
        media_id: &str,
        position: usize,
    ) -> Result<Vec<u8>, ApiError> {
        let path = format!(
            "/api/targets/{}/media/{}/assets/{}/file",
            target_id, media_id, position
        );
        let resp = self.send_raw(Method::GET, &path, None, &[]).await?;
        resp.bytes()
            .await
            .map(|b| b.to_vec())
            .map_err(|e| ApiError::Transport(e.to_string()))
    }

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

    pub async fn list_target_comments(
        &self,
        target_id: &str,
        limit: Option<usize>,
    ) -> Result<Vec<PostComment>, ApiError> {
        let mut q = Vec::new();
        if let Some(lim) = limit {
            q.push(("limit", lim.to_string()));
        }
        self.req_array_field(
            Method::GET,
            &format!("/api/targets/{}/comments", target_id),
            &q,
            "comments",
        )
        .await
    }

    pub async fn list_post_comments(
        &self,
        target_id: &str,
        shortcode: &str,
    ) -> Result<Vec<PostComment>, ApiError> {
        self.req_array_field(
            Method::GET,
            &format!("/api/targets/{}/posts/{}/comments", target_id, shortcode),
            &[],
            "comments",
        )
        .await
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
        self.req_text(
            Method::GET,
            &format!(
                "/api/targets/{}/posts/{}/comments/export",
                target_id, shortcode
            ),
            &[("format", format.to_string())],
        )
        .await
    }

    pub async fn archive_all_comments(
        &self,
        target_id: &str,
        limit_per_post: Option<usize>,
        max_posts: Option<usize>,
    ) -> Result<BatchArchiveStatus, ApiError> {
        self.req_object_field(
            Method::POST,
            &format!("/api/targets/{}/comments/archive-all", target_id),
            Some(json!({
                "limit_per_post": limit_per_post,
                "max_posts": max_posts
            })),
            &[],
            "job",
        )
        .await
    }

    pub async fn comment_archive_status(
        &self,
        target_id: &str,
    ) -> Result<BatchArchiveStatus, ApiError> {
        self.req_object_field(
            Method::GET,
            &format!("/api/targets/{}/comments/archive-status", target_id),
            None,
            &[],
            "job",
        )
        .await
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
        self.req_array_field(Method::GET, "/api/comment-trackers", &[], "trackers")
            .await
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

    pub async fn list_reposts(&self, target_id: &str) -> Result<Vec<EnrichedRepostItem>, ApiError> {
        self.req_array_field(
            Method::GET,
            &format!("/api/targets/{}/reposts", target_id),
            &[],
            "reposts",
        )
        .await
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
}
