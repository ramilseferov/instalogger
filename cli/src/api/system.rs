use futures_util::StreamExt;
use reqwest::Method;
use serde_json::{json, Value};

use super::dto::{
    BackupImportReport, DevLogsResponse, DownloadsSnapshot, NotificationRule,
    NotificationsResponse, ProviderHealth, SettingsSnapshot, StorageOverview, UpdateCheckInfo,
};
use super::{ApiClient, ApiError};

impl ApiClient {
    pub async fn list_downloads(&self) -> Result<DownloadsSnapshot, ApiError> {
        self.req_json(Method::GET, "/api/downloads", None, &[])
            .await
    }

    pub async fn download_action(&self, path: &str) -> Result<Value, ApiError> {
        self.req_value(Method::POST, path, None, &[]).await
    }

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
        self.req_array_field(Method::GET, "/api/notification-rules", &[], "rules")
            .await
    }

    pub async fn upsert_notification_rule(
        &self,
        rule: &NotificationRule,
    ) -> Result<Value, ApiError> {
        let body = serde_json::to_value(rule).map_err(|e| ApiError::Server(e.to_string()))?;
        self.req_value(Method::POST, "/api/notification-rules", Some(body), &[])
            .await
    }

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
        self.req_array_field(Method::GET, "/api/providers/health", &[], "providers")
            .await
    }

    pub async fn reset_providers(&self) -> Result<Value, ApiError> {
        self.req_value(Method::POST, "/api/providers/health/reset", None, &[])
            .await
    }

    pub async fn get_settings(&self) -> Result<SettingsSnapshot, ApiError> {
        self.req_object_field(Method::GET, "/api/settings", None, &[], "settings")
            .await
    }

    pub async fn update_settings(&self, payload: Value) -> Result<Value, ApiError> {
        self.req_value(Method::POST, "/api/settings", Some(payload), &[])
            .await
    }

    pub async fn export_backup(
        &self,
        format: &str,
        scope: &str,
        include_secrets: bool,
        language: &str,
        theme_mode: &str,
    ) -> Result<String, ApiError> {
        self.req_text(
            Method::GET,
            "/api/backup/export",
            &[
                ("format", format.to_string()),
                ("scope", scope.to_string()),
                ("include_secrets", include_secrets.to_string()),
                ("language", language.to_string()),
                ("theme_mode", theme_mode.to_string()),
            ],
        )
        .await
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
        let mut query = build_log_query(level, tag, q, category, problems);
        if let Some(lim) = limit {
            query.push(("limit", lim.to_string()));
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
        query.extend(build_log_query(level, tag, q, category, problems));
        self.req_text(Method::GET, "/api/dev-logs/export", &query)
            .await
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
}

fn build_log_query(
    level: Option<&str>,
    tag: Option<&str>,
    q: Option<&str>,
    category: Option<&str>,
    problems: bool,
) -> Vec<(&'static str, String)> {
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
    if let Some(cat) = category {
        if !cat.is_empty() && !cat.eq_ignore_ascii_case("all") {
            query.push(("category", cat.to_string()));
        }
    }
    if problems {
        query.push(("problems", "true".to_string()));
    }
    query
}
