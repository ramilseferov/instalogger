use serde_json::{json, Value};

use crate::api::ApiError;
use crate::cli::SettingsCmd;
use crate::commands::{with_auth, AppCtx};
use crate::config::{Lang, ThemePolarity};
use crate::i18n::{loc, tr, Key};
use crate::output::prompt;

pub async fn run(ctx: &AppCtx, action: SettingsCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        SettingsCmd::Show => {
            let s = with_auth(ctx, || ctx.api.get_settings()).await?;
            if ctx.out.json {
                ctx.out.print_json(&json!({ "daemon": s, "cli": ctx.cfg }));
                return Ok(());
            }
            ctx.out.section(loc(l, "Arxivçi və Yükləmələr", "Archiver & Downloads", "Архиватор и загрузки", "Arşivci ve İndirmeler"));
            ctx.out.kv(tr(l, Key::SetSpeedPreset), &s.archiver_speed_preset);
            ctx.out.kv(tr(l, Key::SetDownloadWorkers), &s.download_workers.to_string());
            ctx.out.kv(tr(l, Key::SetAutoDownload), bool_str(l, s.auto_download_media));
            ctx.out.kv(tr(l, Key::SetMaxPostsLimit), &s.max_posts_sync_limit.to_string());
            ctx.out.kv(
                tr(l, Key::SetVideoEngine),
                &format!(
                    "{} ({})",
                    bool_str(l, s.yt_dlp_enabled),
                    s.yt_dlp_quality
                ),
            );

            ctx.out.section(loc(l, "İzləyici Qruplaşdırma Hovuzu", "Follower Batching Pool", "Пул группировки подписчиков", "Takipçi Gruplama Havuzu"));
            ctx.out.kv(tr(l, Key::SetFollowerPool), &s.pool_mode);
            ctx.out.kv(loc(l, "Sabit Hədd", "Fixed Threshold", "Фикс. порог", "Sabit Eşik"), &s.pool_fixed_threshold.to_string());
            ctx.out.kv(loc(l, "Faiz Həddi", "Percent Threshold", "Проц. порог", "Yüzde Eşiği"), &format!("{}%", s.pool_percent_threshold));
            ctx.out.kv(loc(l, "Xülasə / Gözləmə", "Digest / Cooldown", "Дайджест / Пауза", "Özet / Bekleme"), &format!("{}m / {}m", s.pool_digest_minutes, s.pool_cooldown_minutes));
            ctx.out.kv(tr(l, Key::SetAntiFlicker), bool_str(l, s.pool_anti_flicker));
            ctx.out.kv(loc(l, "Sıçrayış Xəbərdarlığı", "Spike Alert", "Оповещение о скачке", "Ani Artış Uyarısı"), bool_str(l, s.pool_spike_alert));
            ctx.out.kv(tr(l, Key::SetCompletenessGuard), bool_str(l, s.list_completeness_guard));

            ctx.out.section(loc(l, "Repostlar və Ağıllı Keş", "Reposts & Smart Cache", "Репосты и умный кэш", "Repostlar ve Akıllı Önbellek"));
            ctx.out.kv(tr(l, Key::SetRepostsTracking), bool_str(l, s.reposts_enabled));
            ctx.out.kv(loc(l, "Arxivlərdən İstifadə", "Reuse Archives", "Использовать архивы", "Arşivleri Yeniden Kullan"), bool_str(l, s.reposts_reuse_archives));
            ctx.out.kv(tr(l, Key::SetCacheReposts), bool_str(l, s.reposts_cache_on_open));
            ctx.out.kv(
                loc(l, "Keş Limiti", "Cache Limit", "Лимит кэша", "Önbellek Limiti"),
                &format!("{} MB / {} {}", s.reposts_cache_max_mb, s.reposts_cache_retention_days, loc(l, "gün", "days", "дн.", "gün")),
            );

            ctx.out.section(loc(l, "Bildirişlər və Dil", "Alerts & Language", "Уведомления и язык", "Bildirimler ve Dil"));
            ctx.out.kv(loc(l, "Bildiriş Dili", "Notification Lang", "Язык уведомлений", "Bildirim Dili"), &s.notification_language);
            ctx.out.kv(tr(l, Key::SetTermuxAlerts), bool_str(l, s.enable_termux_api));
            ctx.out.kv(
                "Telegram",
                if s.telegram_bot_token.is_empty() {
                    loc(l, "Tənzimlənməyib", "Not configured", "Не настроено", "Ayarlanmadı")
                } else {
                    loc(l, "Tənzimlənib", "Configured", "Настроено", "Ayarlandı")
                },
            );
            ctx.out.kv(
                loc(l, "Instagram Sessiyası", "Instagram Session", "Сессия Instagram", "Instagram Oturumu"),
                if s.has_session_cookie { tr(l, Key::Connected) } else { tr(l, Key::NotLinked) },
            );

            ctx.out.section(loc(l, "Terminal Seçimləri", "Terminal Preferences", "Настройки терминала", "Terminal Tercihleri"));
            ctx.out.kv(loc(l, "Server", "Host", "Хост", "Sunucu"), ctx.api.base_url());
            ctx.out.kv(tr(l, Key::SetLanguage), ctx.lang.code());
            ctx.out.kv(tr(l, Key::SetTheme), ctx.cfg.theme.as_str());
            ctx.out.kv(loc(l, "Yalnız ASCII", "ASCII Only", "Только ASCII", "Yalnızca ASCII"), bool_str(l, ctx.cfg.ascii_only));
            Ok(())
        }
        SettingsCmd::Set { key, value } => {
            let k = key.trim().to_ascii_lowercase();
            let raw_val = match value {
                Some(v) => v,
                None if k == "telegram_bot_token" => {
                    prompt::read_secret(tr(l, Key::SetTelegramToken), '•')
                        .map_err(|e| ApiError::BadRequest(e.to_string()))?
                }
                None => {
                    return Err(ApiError::BadRequest(format!(
                        "{}: '{}'",
                        loc(l, "Bu ayar üçün dəyər tələb olunur", "Value required for setting", "Требуется значение для параметра", "Bu ayar için değer gerekli"),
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
                ctx.out.ok(&format!(
                    "{}: '{}'",
                    loc(l, "Ayar yeniləndi", "Updated setting", "Параметр обновлён", "Ayar güncellendi"),
                    k
                ));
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
            if let Some(l_arg) = lang {
                if l_arg.eq_ignore_ascii_case("auto") {
                    updated.language = "auto".into();
                } else if let Some(parsed) = Lang::parse(&l_arg) {
                    updated.language = parsed.code().into();
                } else {
                    return Err(ApiError::BadRequest(
                        loc(l, "Dəstəklənən dillər: auto, az, en, ru, tr", "Supported languages: auto, az, en, ru, tr", "Поддерживаемые языки: auto, az, en, ru, tr", "Desteklenen diller: auto, az, en, ru, tr").into(),
                    ));
                }
            }
            if let Some(t) = theme {
                updated.theme = ThemePolarity::parse(&t).ok_or_else(|| {
                    ApiError::BadRequest(
                        loc(l, "Dəstəklənən temalar: auto, dark, light", "Supported themes: auto, dark, light", "Поддерживаемые темы: auto, dark, light", "Desteklenen temalar: auto, dark, light").into(),
                    )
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
                ctx.out.ok(loc(
                    l,
                    "Terminal seçimləri saxlanıldı (~/.instalogger/cli.toml)",
                    "Saved terminal preferences (~/.instalogger/cli.toml)",
                    "Настройки терминала сохранены (~/.instalogger/cli.toml)",
                    "Terminal tercihleri kaydedildi (~/.instalogger/cli.toml)",
                ));
            }
            Ok(())
        }
    }
}

fn bool_str(lang: Lang, b: bool) -> &'static str {
    if b { tr(lang, Key::Enabled) } else { tr(lang, Key::Disabled) }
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
