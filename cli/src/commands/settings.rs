use serde_json::{json, Value};

use crate::api::ApiError;
use crate::cli::SettingsCmd;
use crate::commands::{with_auth, AppCtx};
use crate::config::{Lang, ThemePolarity};
use crate::output::prompt;

pub async fn run(ctx: &AppCtx, action: SettingsCmd) -> Result<(), ApiError> {
    match action {
        SettingsCmd::Show => {
            let s = with_auth(ctx, || ctx.api.get_settings()).await?;
            if ctx.out.json {
                ctx.out.print_json(&json!({ "daemon": s, "cli": ctx.cfg }));
                return Ok(());
            }
            ctx.out.section("Archiver & Downloads");
            ctx.out.kv("Speed Preset", &s.archiver_speed_preset);
            ctx.out.kv("Download Workers", &s.download_workers.to_string());
            ctx.out.kv("Auto Download", bool_str(s.auto_download_media));
            ctx.out.kv("Max Posts Sync", &s.max_posts_sync_limit.to_string());
            ctx.out.kv(
                "Video Engine",
                &format!(
                    "{} ({})",
                    bool_str(s.yt_dlp_enabled),
                    s.yt_dlp_quality
                ),
            );

            ctx.out.section("Follower Batching Pool");
            ctx.out.kv("Pool Mode", &s.pool_mode);
            ctx.out.kv("Fixed Threshold", &s.pool_fixed_threshold.to_string());
            ctx.out.kv("Percent Threshold", &format!("{}%", s.pool_percent_threshold));
            ctx.out.kv("Digest / Cooldown", &format!("{}m / {}m", s.pool_digest_minutes, s.pool_cooldown_minutes));
            ctx.out.kv("Anti-Flicker", bool_str(s.pool_anti_flicker));
            ctx.out.kv("Spike Alert", bool_str(s.pool_spike_alert));
            ctx.out.kv("Completeness Guard", bool_str(s.list_completeness_guard));

            ctx.out.section("Reposts & Smart Cache");
            ctx.out.kv("Reposts Tracking", bool_str(s.reposts_enabled));
            ctx.out.kv("Reuse Archives", bool_str(s.reposts_reuse_archives));
            ctx.out.kv("Cache On Open", bool_str(s.reposts_cache_on_open));
            ctx.out.kv("Cache Limit", &format!("{} MB / {} days", s.reposts_cache_max_mb, s.reposts_cache_retention_days));

            ctx.out.section("Alerts & Language");
            ctx.out.kv("Notification Lang", &s.notification_language);
            ctx.out.kv("Termux Alerts", bool_str(s.enable_termux_api));
            ctx.out.kv(
                "Telegram",
                if s.telegram_bot_token.is_empty() {
                    "Not configured"
                } else {
                    "Configured"
                },
            );
            ctx.out.kv("Instagram Session", if s.has_session_cookie { "Connected" } else { "Not Linked" });

            ctx.out.section("Terminal Preferences");
            ctx.out.kv("Host", ctx.api.base_url());
            ctx.out.kv("CLI Language", ctx.lang.code());
            ctx.out.kv("Theme Polarity", ctx.cfg.theme.as_str());
            ctx.out.kv("ASCII Only", bool_str(ctx.cfg.ascii_only));
            Ok(())
        }
        SettingsCmd::Set { key, value } => {
            let k = key.trim().to_ascii_lowercase();
            let raw_val = match value {
                Some(v) => v,
                None if k == "telegram_bot_token" => {
                    prompt::read_secret("Telegram Bot Token", '•')
                        .map_err(|e| ApiError::BadRequest(e.to_string()))?
                }
                None => {
                    return Err(ApiError::BadRequest(format!(
                        "Value required for setting '{}'",
                        k
                    )));
                }
            };
            let typed = parse_setting_value(&k, &raw_val)?;
            let mut map = serde_json::Map::new();
            map.insert(k.clone(), typed);
            let resp = with_auth(ctx, || ctx.api.update_settings(Value::Object(map.clone()))).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Updated setting '{}'", k));
            }
            Ok(())
        }
        SettingsCmd::Cli {
            host,
            lang,
            theme,
            ascii,
            export_dir,
        } => {
            let mut updated = ctx.cfg.clone();
            if let Some(h) = host {
                updated.host = crate::config::normalize_host_url(&h);
            }
            if let Some(l) = lang {
                if l.eq_ignore_ascii_case("auto") {
                    updated.language = "auto".into();
                } else if let Some(parsed) = Lang::parse(&l) {
                    updated.language = parsed.code().into();
                } else {
                    return Err(ApiError::BadRequest(
                        "Supported languages: auto, az, en, ru, tr".into(),
                    ));
                }
            }
            if let Some(t) = theme {
                updated.theme = ThemePolarity::parse(&t).ok_or_else(|| {
                    ApiError::BadRequest("Supported themes: auto, dark, light".into())
                })?;
            }
            if let Some(a) = ascii {
                updated.ascii_only = a;
            }
            if let Some(dir) = export_dir {
                updated.default_export_dir = dir;
            }
            updated
                .save()
                .map_err(|e| ApiError::Server(e.to_string()))?;
            if ctx.out.json {
                ctx.out.print_json(&updated);
            } else {
                ctx.out.ok("Saved terminal preferences (~/.instalogger/cli.toml)");
            }
            Ok(())
        }
    }
}

fn bool_str(b: bool) -> &'static str {
    if b { "Enabled" } else { "Disabled" }
}

fn parse_bool(raw: &str) -> Result<bool, ApiError> {
    match raw.trim().to_ascii_lowercase().as_str() {
        "true" | "1" | "yes" | "on" => Ok(true),
        "false" | "0" | "no" | "off" => Ok(false),
        _ => Err(ApiError::BadRequest(format!(
            "Invalid boolean '{}': use true/false or on/off",
            raw
        ))),
    }
}

fn parse_setting_value(key: &str, raw: &str) -> Result<Value, ApiError> {
    match key {
        "enable_termux_api"
        | "pool_anti_flicker"
        | "pool_spike_alert"
        | "pool_apply_following"
        | "pool_suppress_logs"
        | "list_completeness_guard"
        | "yt_dlp_enabled"
        | "auto_download_media"
        | "reposts_enabled"
        | "reposts_reuse_archives"
        | "reposts_cache_on_open"
        | "reposts_notify_new"
        | "reposts_notify_vanished" => Ok(json!(parse_bool(raw)?)),
        "pool_fixed_threshold"
        | "pool_digest_minutes"
        | "pool_cooldown_minutes"
        | "download_workers"
        | "max_posts_sync_limit"
        | "reposts_cache_max_mb"
        | "reposts_cache_retention_days"
        | "log_max_entries"
        | "comment_archive_concurrency"
        | "comment_archive_max_per_post" => {
            let n: i64 = raw.trim().parse().map_err(|_| {
                ApiError::BadRequest(format!("Expected integer for '{}'", key))
            })?;
            Ok(json!(n))
        }
        "pool_percent_threshold" => {
            let f: f64 = raw.trim().parse().map_err(|_| {
                ApiError::BadRequest(format!("Expected number for '{}'", key))
            })?;
            Ok(json!(f))
        }
        "telegram_bot_token"
        | "telegram_chat_id"
        | "notification_language"
        | "pool_mode"
        | "archiver_speed_preset"
        | "yt_dlp_quality"
        | "log_min_level" => Ok(json!(raw.trim())),
        "session_cookie" | "clear_session_cookie" => Err(ApiError::BadRequest(
            "Use `instalogger session set` or `instalogger session clear` for session cookies."
                .into(),
        )),
        _ => Err(ApiError::BadRequest(format!(
            "Unknown setting key '{}'",
            key
        ))),
    }
}
