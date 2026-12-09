use anyhow::{anyhow, Result};
use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use std::sync::Arc;
use tokio::process::Command;
use tracing::info;

use crate::models::RelationshipUser;
use crate::network::NetworkShieldService;
use crate::scheduler::ProfileSnapshot;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BlitzSlide {
    pub position: i64,
    pub media_type: String,
    pub cdn_url: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BlitzItem {
    pub id: String,
    pub shortcode: String,
    pub media_type: String,
    #[serde(default)]
    pub highlight_title: Option<String>,
    pub cdn_url: String,
    pub caption: String,
    pub posted_at: i64,
    pub target_id: Option<String>,
    pub relative_file_path: Option<String>,
    #[serde(default)]
    pub slides: Vec<BlitzSlide>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FetchedComment {
    pub id: String,
    #[serde(default)]
    pub post_id: String,
    #[serde(default)]
    pub parent_comment_id: Option<String>,
    pub author_username: String,
    #[serde(default)]
    pub author_full_name: String,
    #[serde(default)]
    pub is_verified: bool,
    pub text: String,
    #[serde(default)]
    pub like_count: i64,
    #[serde(default)]
    pub reply_count: i64,
    #[serde(default)]
    pub created_at: String,
    #[serde(default = "default_complete")]
    pub collection_status: String,
    #[serde(default)]
    pub media_key: Option<String>,
    #[serde(default)]
    pub media_type: Option<String>,
    #[serde(default)]
    pub media_url: Option<String>,
    #[serde(default)]
    pub media_preview_url: Option<String>,
    #[serde(default)]
    pub media_width: i64,
    #[serde(default)]
    pub media_height: i64,
    #[serde(default)]
    pub media_title: Option<String>,
}

fn default_complete() -> String {
    "complete".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FetchCommentsResult {
    pub comments: Vec<FetchedComment>,
    #[serde(default)]
    pub source: String,
    #[serde(default)]
    pub diagnostics: Vec<String>,
    #[serde(default)]
    pub error_message: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BlitzResult {
    pub status: String,
    pub profile: Option<ProfileSnapshot>,
    pub items: Vec<BlitzItem>,
    pub count: usize,
    #[serde(default)]
    pub posts_authoritative: bool,
    #[serde(default)]
    pub stories_authoritative: bool,
    #[serde(default)]
    pub highlights_authoritative: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HydrateSingleResult {
    pub status: String,
    #[serde(default)]
    pub provider: Option<String>,
    #[serde(default)]
    pub actual_path: Option<String>,
    #[serde(default)]
    pub file_size: i64,
    #[serde(default)]
    pub speed_bps: i64,
    #[serde(default)]
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RelayGatewayTestResult {
    pub ok: bool,
    pub status: String,
    #[serde(default)]
    pub http_code: i64,
    #[serde(default)]
    pub latency_ms: i64,
    #[serde(default)]
    pub message: String,
    #[serde(default)]
    pub sample_username: Option<String>,
    #[serde(default)]
    pub provider: Option<String>,
    #[serde(default)]
    pub zero_credit: bool,
    #[serde(default)]
    pub remote_remaining: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RelayQuotaSyncItem {
    pub key_id: String,
    #[serde(default)]
    pub provider: String,
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub skipped: bool,
    #[serde(default)]
    pub remaining: Option<i64>,
    #[serde(default)]
    pub used: Option<i64>,
    #[serde(default)]
    pub limit: Option<i64>,
    #[serde(default)]
    pub message: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RelayQuotaSyncResult {
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub synced: usize,
    #[serde(default)]
    pub results: Vec<RelayQuotaSyncItem>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RelationshipsResult {
    pub status: String,
    #[serde(default)]
    pub has_session: bool,
    #[serde(default)]
    pub followers: Vec<RelationshipUser>,
    #[serde(default)]
    pub following: Vec<RelationshipUser>,
    #[serde(default)]
    pub message: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FetchedRepostItem {
    pub original_shortcode: String,
    #[serde(default)]
    pub original_media_id: Option<String>,
    #[serde(default)]
    pub original_author_username: String,
    #[serde(default)]
    pub original_author_full_name: String,
    #[serde(default)]
    pub media_type: String,
    #[serde(default)]
    pub caption: String,
    #[serde(default)]
    pub thumbnail_url: String,
    #[serde(default)]
    pub reposted_at: i64,
    #[serde(default)]
    pub is_own_post: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FetchRepostsResult {
    pub status: String,
    #[serde(default)]
    pub is_private: bool,
    #[serde(default)]
    pub authoritative: bool,
    #[serde(default)]
    pub has_more_pages: bool,
    #[serde(default)]
    pub confirmed_empty: bool,
    #[serde(default)]
    pub items: Vec<FetchedRepostItem>,
    #[serde(default)]
    pub count: usize,
    #[serde(default)]
    pub message: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ResolveRepostMediaResult {
    pub status: String,
    #[serde(default)]
    pub cached: bool,
    #[serde(default)]
    pub relative_cache_path: Option<String>,
    #[serde(default)]
    pub media_url: Option<String>,
    #[serde(default)]
    pub media_type: Option<String>,
    #[serde(default)]
    pub file_size_bytes: i64,
    #[serde(default)]
    pub author_username: Option<String>,
    #[serde(default)]
    pub caption: Option<String>,
    #[serde(default)]
    pub thumbnail_url: Option<String>,
    #[serde(default)]
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AccountAboutResult {
    pub status: String,
    #[serde(default)]
    pub target_id: Option<String>,
    #[serde(default)]
    pub joined_date: Option<String>,
    #[serde(default)]
    pub country: Option<String>,
    #[serde(default)]
    pub is_verified: bool,
    #[serde(default)]
    pub requires_session: bool,
    #[serde(default)]
    pub source: String,
}

#[derive(Clone)]
pub struct WorkerBridge {
    pub python_bin: String,
    pub script_path: PathBuf,
    pub network_shield: Option<Arc<NetworkShieldService>>,
}

impl WorkerBridge {
    pub fn new(script_path: PathBuf) -> Self {
        Self {
            python_bin: "python3".to_string(),
            script_path,
            network_shield: None,
        }
    }

    pub fn with_network_shield(mut self, shield: Arc<NetworkShieldService>) -> Self {
        self.network_shield = Some(shield);
        self
    }

    fn python_cmd(&self) -> Command {
        self.python_cmd_with_policy(None)
    }

    fn python_cmd_with_policy(&self, gateway_policy: Option<&str>) -> Command {
        let mut cmd = Command::new(&self.python_bin);
        cmd.env("INSTALOGGER_ARCHIVES_DIR", crate::vault::archives_root());
        if let Some(policy) = gateway_policy {
            let clean = policy.trim();
            if !clean.is_empty() {
                cmd.env("INSTALOGGER_TARGET_GATEWAY_POLICY", clean);
            }
        }
        if let Some(ref shield) = self.network_shield {
            for (k, v) in shield.python_env_vars() {
                cmd.env(k, v);
            }
        }
        cmd
    }

    fn notify_rate_limit_if_detected(&self, action: &str, stdout: &str, stderr: &str) {
        let Some(ref shield) = self.network_shield else {
            return;
        };
        let lower_out = stdout.to_ascii_lowercase();
        let lower_err = stderr.to_ascii_lowercase();
        if lower_out.contains("\"rate_limited_route\":true")
            || lower_out.contains("\"rate_limited_route\": true")
            || lower_err.contains("[shield_rate_limit]")
            || lower_err.contains("is_from_rle")
        {
            shield.report_rate_limit(action);
        }
    }

    fn forward_worker_stderr(action: &str, stderr: &str) {
        for raw_line in stderr.lines() {
            let trimmed = raw_line.trim();
            if trimmed.is_empty() {
                continue;
            }
            if let Some(json_part) = trimmed.strip_prefix("[ENGINE_LOG]") {
                if let Ok(v) = serde_json::from_str::<serde_json::Value>(json_part.trim()) {
                    let level = v.get("level").and_then(|x| x.as_str()).unwrap_or("I");
                    let tag = v.get("tag").and_then(|x| x.as_str()).unwrap_or("PythonEngine");
                    let msg = v.get("message").and_then(|x| x.as_str()).unwrap_or("");
                    if !msg.is_empty() {
                        crate::api::dev_logs::push_dev_log(level, tag, msg);
                    }
                    continue;
                }
            }
            let lower = trimmed.to_lowercase();
            let lvl = if lower.contains("traceback") || lower.contains("error") || lower.contains("exception") {
                "E"
            } else if lower.contains("warn") {
                "W"
            } else {
                "D"
            };
            crate::api::dev_logs::push_dev_log(lvl, &format!("PyWorker:{}", action), trimmed);
        }
    }

    pub async fn check_profile(
        &self,
        target: &str,
        session_path: Option<&str>,
        gateway_policy: Option<&str>,
    ) -> Result<ProfileSnapshot> {
        let mut cmd = self.python_cmd_with_policy(gateway_policy);
        cmd.arg(&self.script_path)
            .arg("check_profile")
            .arg("--target")
            .arg(target);

        if let Some(sess) = session_path {
            cmd.arg("--session").arg(sess);
        }

        let output = cmd.output().await?;
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        Self::forward_worker_stderr("check_profile", &stderr);
        self.notify_rate_limit_if_detected("check_profile", &stdout, &stderr);

        if !output.status.success() || stdout.trim().is_empty() {
            return Err(anyhow!(
                "Worker command failed (exit code {:?}): {}. Output: {}",
                output.status.code(),
                stderr.trim(),
                stdout.trim()
            ));
        }

        let parsed: serde_json::Value = serde_json::from_str(stdout.trim())
            .map_err(|e| anyhow!("Failed to parse check_profile JSON: {}. Output: {}", e, stdout))?;

        if parsed.get("status").and_then(|s| s.as_str()) != Some("ok") {
            return Err(anyhow!(
                "Worker error: {}",
                parsed.get("message").and_then(|m| m.as_str()).unwrap_or("unknown")
            ));
        }

        let profile_val = parsed
            .get("profile")
            .ok_or_else(|| anyhow!("Missing profile key in response"))?;

        let profile: ProfileSnapshot = serde_json::from_value(profile_val.clone())?;
        Ok(profile)
    }

    pub async fn archive_blitz(
        &self,
        target: &str,
        output_dir: &str,
        session_path: Option<&str>,
        limit: i64,
        gateway_policy: Option<&str>,
    ) -> Result<BlitzResult> {
        let mut cmd = self.python_cmd_with_policy(gateway_policy);
        cmd.arg(&self.script_path)
            .arg("archive_blitz")
            .arg("--target")
            .arg(target)
            .arg("--output-dir")
            .arg(output_dir)
            .arg("--limit")
            .arg(limit.to_string());

        if let Some(sess) = session_path {
            cmd.arg("--session").arg(sess);
        }

        let output = cmd.output().await?;
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        Self::forward_worker_stderr("archive_blitz", &stderr);
        self.notify_rate_limit_if_detected("archive_blitz", &stdout, &stderr);

        if !output.status.success() || stdout.trim().is_empty() {
            return Err(anyhow!(
                "Worker archive_blitz failed (exit code {:?}): {}. Output: {}",
                output.status.code(),
                stderr.trim(),
                stdout.trim()
            ));
        }

        let res: BlitzResult = serde_json::from_str(stdout.trim())
            .map_err(|e| anyhow!("Failed to parse archive_blitz JSON: {}. Output: {}", e, stdout))?;

        Ok(res)
    }

    pub async fn hydrate_single(
        &self,
        target_id: &str,
        item_id: &str,
        shortcode: &str,
        media_type: &str,
        cdn_url: &str,
        rel_path: &str,
        output_dir: &str,
        caption: &str,
        cookie_file: Option<&str>,
        quality: &str,
        yt_dlp_enabled: bool,
    ) -> Result<HydrateSingleResult> {
        let mut cmd = self.python_cmd();
        cmd.kill_on_drop(true)
            .arg(&self.script_path)
            .arg("hydrate_single")
            .arg("--target-id")
            .arg(target_id)
            .arg("--item-id")
            .arg(item_id)
            .arg("--shortcode")
            .arg(shortcode)
            .arg("--media-type")
            .arg(media_type)
            .arg("--cdn-url")
            .arg(cdn_url)
            .arg("--rel-path")
            .arg(rel_path)
            .arg("--output-dir")
            .arg(output_dir)
            .arg("--caption")
            .arg(caption)
            .arg("--quality")
            .arg(quality)
            .arg("--yt-dlp-enabled")
            .arg(if yt_dlp_enabled { "true" } else { "false" });

        if let Some(c) = cookie_file {
            cmd.arg("--cookies").arg(c);
        }

        let output = cmd.output().await?;
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        Self::forward_worker_stderr("hydrate_single", &stderr);
        self.notify_rate_limit_if_detected("hydrate_single", &stdout, &stderr);
        let last_line = stdout.lines().rev().find(|l| l.trim().starts_with('{')).unwrap_or("");

        if !output.status.success() || last_line.is_empty() {
            return Err(anyhow!(
                "Hydrate single failed (exit {:?}): {}",
                output.status.code(),
                stderr.trim()
            ));
        }

        let parsed: HydrateSingleResult = serde_json::from_str(last_line)
            .map_err(|e| anyhow!("Invalid hydrate_single JSON: {}", e))?;
        if parsed.status != "ok" {
            return Err(anyhow!(
                "{}",
                parsed.error.unwrap_or_else(|| "Download failed".to_string())
            ));
        }
        Ok(parsed)
    }

    pub async fn hydrate_assets(
        &self,
        target_id: &str,
        input_json_path: &str,
        output_dir: &str,
    ) -> Result<()> {
        let mut cmd = self.python_cmd();
        cmd.arg(&self.script_path)
            .arg("hydrate_assets")
            .arg("--target-id")
            .arg(target_id)
            .arg("--input-json")
            .arg(input_json_path)
            .arg("--output-dir")
            .arg(output_dir);

        let output = cmd.output().await?;
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        Self::forward_worker_stderr("hydrate_assets", &stderr);

        if !output.status.success() {
            return Err(anyhow!(
                "Worker hydrate_assets failed (exit code {:?}): {}. Output: {}",
                output.status.code(),
                stderr.trim(),
                stdout.trim()
            ));
        }

        info!("Hydrate assets output: {}", stdout);
        Ok(())
    }

    pub async fn fetch_relationships(
        &self,
        target: &str,
        target_id: Option<&str>,
        session_path: Option<&str>,
        limit: usize,
        gateway_policy: Option<&str>,
    ) -> Result<RelationshipsResult> {
        let mut cmd = self.python_cmd_with_policy(gateway_policy);
        cmd.arg(&self.script_path)
            .arg("fetch_relationships")
            .arg("--target")
            .arg(target)
            .arg("--limit")
            .arg(limit.to_string());

        if let Some(uid) = target_id {
            cmd.arg("--target-id").arg(uid);
        }
        if let Some(sess) = session_path {
            cmd.arg("--session").arg(sess);
        }

        let output = cmd.output().await?;
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        Self::forward_worker_stderr("fetch_relationships", &stderr);
        self.notify_rate_limit_if_detected("fetch_relationships", &stdout, &stderr);
        let last_line = stdout.lines().rev().find(|l| l.trim().starts_with('{')).unwrap_or("");

        if !output.status.success() || last_line.is_empty() {
            return Err(anyhow!(
                "Worker fetch_relationships failed (exit {:?}): {}",
                output.status.code(),
                stderr.trim()
            ));
        }

        let parsed: RelationshipsResult = serde_json::from_str(last_line)
            .map_err(|e| anyhow!("Invalid fetch_relationships JSON: {}", e))?;
        Ok(parsed)
    }

    pub async fn fetch_comments_detailed(
        &self,
        shortcode: &str,
        session_path: Option<&str>,
        limit: usize,
        gateway_policy: Option<&str>,
    ) -> Result<FetchCommentsResult> {
        let mut cmd = self.python_cmd_with_policy(gateway_policy);
        cmd.arg(&self.script_path)
            .arg("fetch_comments")
            .arg("--shortcode")
            .arg(shortcode)
            .arg("--limit")
            .arg(limit.to_string());
        if let Some(sess) = session_path {
            cmd.arg("--session").arg(sess);
        }
        let output = cmd.output().await?;
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        Self::forward_worker_stderr("fetch_comments", &stderr);
        self.notify_rate_limit_if_detected("fetch_comments", &stdout, &stderr);
        let last_line = stdout.lines().rev().find(|l| l.trim().starts_with('{')).unwrap_or("");
        if !output.status.success() || last_line.is_empty() {
            return Err(anyhow!(
                "Worker fetch_comments failed (exit {:?}): {}",
                output.status.code(),
                stderr.trim()
            ));
        }
        let parsed: serde_json::Value = serde_json::from_str(last_line)
            .map_err(|e| anyhow!("Invalid fetch_comments JSON: {}", e))?;
        if parsed.get("status").and_then(|s| s.as_str()) != Some("ok") {
            return Err(anyhow!(
                "{}",
                parsed.get("message").and_then(|m| m.as_str()).unwrap_or("Comments fetch failed")
            ));
        }
        let comments: Vec<FetchedComment> = serde_json::from_value(
            parsed.get("comments").cloned().unwrap_or_else(|| serde_json::json!([])),
        )?;
        let source = parsed
            .get("source")
            .and_then(|s| s.as_str())
            .unwrap_or("unknown")
            .to_string();
        let diagnostics: Vec<String> = parsed
            .get("diagnostics")
            .and_then(|d| serde_json::from_value(d.clone()).ok())
            .unwrap_or_default();
        let error_message = parsed
            .get("error_message")
            .and_then(|s| s.as_str())
            .map(|s| s.to_string());
        Ok(FetchCommentsResult {
            comments,
            source,
            diagnostics,
            error_message,
        })
    }

    pub async fn fetch_comments(
        &self,
        shortcode: &str,
        session_path: Option<&str>,
        limit: usize,
        gateway_policy: Option<&str>,
    ) -> Result<Vec<FetchedComment>> {
        Ok(self
            .fetch_comments_detailed(shortcode, session_path, limit, gateway_policy)
            .await?
            .comments)
    }

    pub async fn fetch_reposts(
        &self,
        target: &str,
        session_path: Option<&str>,
        limit: usize,
        gateway_policy: Option<&str>,
    ) -> Result<FetchRepostsResult> {
        let mut cmd = self.python_cmd_with_policy(gateway_policy);
        cmd.arg(&self.script_path)
            .arg("fetch_reposts")
            .arg("--target")
            .arg(target)
            .arg("--limit")
            .arg(limit.to_string());
        if let Some(sess) = session_path {
            cmd.arg("--session").arg(sess);
        }
        let output = cmd.output().await?;
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        Self::forward_worker_stderr("fetch_reposts", &stderr);
        self.notify_rate_limit_if_detected("fetch_reposts", &stdout, &stderr);
        let last_line = stdout.lines().rev().find(|l| l.trim().starts_with('{')).unwrap_or("");
        if !output.status.success() || last_line.is_empty() {
            return Err(anyhow!(
                "Worker fetch_reposts failed (exit {:?}): {}",
                output.status.code(),
                stderr.trim()
            ));
        }
        let parsed: FetchRepostsResult = serde_json::from_str(last_line)
            .map_err(|e| anyhow!("Invalid fetch_reposts JSON: {}", e))?;
        Ok(parsed)
    }

    pub async fn resolve_repost_media(
        &self,
        shortcode: &str,
        media_type: &str,
        session_path: Option<&str>,
        cache_dir: &str,
        should_cache: bool,
        quality: &str,
        gateway_policy: Option<&str>,
    ) -> Result<ResolveRepostMediaResult> {
        let mut cmd = self.python_cmd_with_policy(gateway_policy);
        cmd.arg(&self.script_path)
            .arg("resolve_repost_media")
            .arg("--shortcode")
            .arg(shortcode)
            .arg("--media-type")
            .arg(media_type)
            .arg("--cache-dir")
            .arg(cache_dir)
            .arg("--should-cache")
            .arg(if should_cache { "true" } else { "false" })
            .arg("--quality")
            .arg(quality);
        if let Some(sess) = session_path {
            cmd.arg("--session").arg(sess);
        }
        let output = cmd.output().await?;
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        Self::forward_worker_stderr("resolve_repost_media", &stderr);
        let last_line = stdout.lines().rev().find(|l| l.trim().starts_with('{')).unwrap_or("");
        if !output.status.success() || last_line.is_empty() {
            return Err(anyhow!(
                "Worker resolve_repost_media failed (exit {:?}): {}",
                output.status.code(),
                stderr.trim()
            ));
        }
        let parsed: ResolveRepostMediaResult = serde_json::from_str(last_line)
            .map_err(|e| anyhow!("Invalid resolve_repost_media JSON: {}", e))?;
        Ok(parsed)
    }

    pub async fn test_relay_gateway(
        &self,
        probe: &str,
        key_id: Option<&str>,
        live_probe: bool,
    ) -> Result<RelayGatewayTestResult> {
        let mut cmd = self.python_cmd();
        cmd.arg(&self.script_path)
            .arg("test_relay_gateway")
            .arg("--probe")
            .arg(probe);
        if let Some(kid) = key_id {
            cmd.arg("--key-id").arg(kid);
        }
        if live_probe {
            cmd.arg("--live-probe");
        }
        let output = cmd.output().await?;
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        Self::forward_worker_stderr("test_relay_gateway", &stderr);
        let last_line = stdout
            .lines()
            .rev()
            .find(|l| l.trim().starts_with('{'))
            .unwrap_or("");
        if !output.status.success() || last_line.is_empty() {
            return Err(anyhow!(
                "Worker test_relay_gateway failed (exit {:?}): {}",
                output.status.code(),
                stderr.trim()
            ));
        }
        let parsed: RelayGatewayTestResult = serde_json::from_str(last_line)
            .map_err(|e| anyhow!("Invalid test_relay_gateway JSON: {}", e))?;
        Ok(parsed)
    }

    pub async fn sync_relay_quotas(&self, key_id: Option<&str>) -> Result<RelayQuotaSyncResult> {
        let mut cmd = self.python_cmd();
        cmd.arg(&self.script_path).arg("sync_gateway_quotas");
        if let Some(kid) = key_id {
            cmd.arg("--key-id").arg(kid);
        }
        let output = cmd.output().await?;
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        Self::forward_worker_stderr("sync_gateway_quotas", &stderr);
        let last_line = stdout
            .lines()
            .rev()
            .find(|l| l.trim().starts_with('{'))
            .unwrap_or("");
        if !output.status.success() || last_line.is_empty() {
            return Err(anyhow!(
                "Worker sync_gateway_quotas failed (exit {:?}): {}",
                output.status.code(),
                stderr.trim()
            ));
        }
        let parsed: RelayQuotaSyncResult = serde_json::from_str(last_line)
            .map_err(|e| anyhow!("Invalid sync_gateway_quotas JSON: {}", e))?;
        Ok(parsed)
    }

    pub async fn fetch_account_about(
        &self,
        username: &str,
        target_id: Option<&str>,
        session_path: Option<&str>,
        gateway_policy: Option<&str>,
    ) -> Result<AccountAboutResult> {
        let mut cmd = self.python_cmd_with_policy(gateway_policy);
        cmd.arg(&self.script_path)
            .arg("fetch_account_about")
            .arg("--target")
            .arg(username);
        if let Some(tid) = target_id.filter(|s| !s.trim().is_empty()) {
            cmd.arg("--target-id").arg(tid);
        }
        if let Some(sess) = session_path {
            cmd.arg("--session").arg(sess);
        }
        let output = cmd.output().await?;
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        Self::forward_worker_stderr("fetch_account_about", &stderr);
        let last_line = stdout
            .lines()
            .rev()
            .find(|l| l.trim().starts_with('{'))
            .unwrap_or("");
        if !output.status.success() || last_line.is_empty() {
            return Err(anyhow!(
                "Worker fetch_account_about failed (exit {:?}): {}",
                output.status.code(),
                stderr.trim()
            ));
        }
        let parsed: AccountAboutResult = serde_json::from_str(last_line)
            .map_err(|e| anyhow!("Invalid fetch_account_about JSON: {}", e))?;
        Ok(parsed)
    }
}
