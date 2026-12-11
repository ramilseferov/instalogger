use std::time::{SystemTime, UNIX_EPOCH};

use serde_json::json;

use crate::api::dto::GatewaySnapshot;
use crate::api::ApiError;
use crate::cli::{GatewayCmd, GatewayKeysCmd};
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{
    loc, t_capability, t_gateway_mode, t_gateway_status, t_yes_no, tr, Key,
};
use crate::output::progress::spinner;
use crate::output::prompt;
use crate::output::render_bar;
use crate::output::table::{render_responsive, Column};

pub async fn run(ctx: &AppCtx, action: GatewayCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        GatewayCmd::Status => {
            let gw = with_auth(ctx, || ctx.api.get_gateway()).await?;
            if ctx.out.json {
                ctx.out.print_json(&gw);
                return Ok(());
            }
            print_gateway_overview(ctx, &gw);
            Ok(())
        }
        GatewayCmd::Mode { mode } => {
            let gw = with_auth(ctx, || ctx.api.update_gateway(json!({ "mode": mode }))).await?;
            if ctx.out.json {
                ctx.out.print_json(&gw);
            } else {
                ctx.out.ok(&format!(
                    "{}: {}",
                    loc(
                        l,
                        "Bulud API marşrut rejimi",
                        "Cloud API routing mode",
                        "Режим маршрутизации Облачного API",
                        "Bulut API yönlendirme modu"
                    ),
                    t_gateway_mode(l, &gw.mode)
                ));
            }
            Ok(())
        }
        GatewayCmd::Plan { plan } => {
            let gw = with_auth(ctx, || ctx.api.update_gateway(json!({ "plan": plan }))).await?;
            if ctx.out.json {
                ctx.out.print_json(&gw);
            } else {
                ctx.out.ok(&format!(
                    "{}: {}",
                    loc(
                        l,
                        "Standart plan yeniləndi",
                        "Default plan updated",
                        "Тариф по умолчанию обновлён",
                        "Varsayılan plan güncellendi"
                    ),
                    gw.plan
                ));
            }
            Ok(())
        }
        GatewayCmd::Endpoint { url } => {
            let trimmed = url.trim();
            let value = if trimmed.is_empty()
                || trimmed.eq_ignore_ascii_case("default")
                || trimmed.eq_ignore_ascii_case("clear")
            {
                ""
            } else {
                trimmed
            };
            let gw = with_auth(ctx, || {
                ctx.api.update_gateway(json!({ "base_url": value }))
            })
            .await?;
            if ctx.out.json {
                ctx.out.print_json(&gw);
            } else {
                let shown = if gw.base_url.trim().is_empty() {
                    tr(l, Key::NotSet)
                } else {
                    gw.base_url.as_str()
                };
                ctx.out
                    .ok(&format!("{}: {}", tr(l, Key::GatewayEndpoint), shown));
            }
            Ok(())
        }
        GatewayCmd::Features {
            stories,
            comments,
            profiles,
            posts,
            audience,
        } => {
            let payload = json!({
                "features": {
                    "stories": stories,
                    "comments": comments,
                    "profiles": profiles,
                    "posts": posts,
                    "audience": audience,
                }
            });
            let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
            if ctx.out.json {
                ctx.out.print_json(&gw);
            } else {
                ctx.out.ok(loc(
                    l,
                    "Bulud API istifadə sahələri yeniləndi.",
                    "Updated Cloud API feature scopes.",
                    "Области Облачного API обновлены.",
                    "Bulut API kullanım kapsamları güncellendi.",
                ));
            }
            Ok(())
        }
        GatewayCmd::Providers => {
            let gw = with_auth(ctx, || ctx.api.get_gateway()).await?;
            if ctx.out.json {
                ctx.out.print_json(&json!({
                    "providers_catalog": gw.providers_catalog,
                    "capability_coverage": gw.capability_coverage
                }));
                return Ok(());
            }
            print_providers_catalog(ctx, &gw);
            print_capability_coverage(ctx, &gw);
            Ok(())
        }
        GatewayCmd::SyncQuotas { key } => {
            let sp = spinner(
                &ctx.out,
                loc(
                    l,
                    "Canlı provayder balansları yenilənir (0 kredit)...",
                    "Syncing live provider balances (0-credit)...",
                    "Синхронизация балансов провайдеров (0 кредитов)...",
                    "Canlı sağlayıcı bakiyeleri eşitleniyor (0 kredi)...",
                ),
            );
            let res = with_auth(ctx, || ctx.api.sync_gateway_quotas(key.as_deref())).await;
            sp.finish_and_clear();
            let sync = res?;
            if ctx.out.json {
                ctx.out.print_json(&sync);
                return Ok(());
            }
            if sync.status == "error" {
                ctx.out.err(sync.message.as_deref().unwrap_or(loc(
                    l,
                    "Provayder balansları yenilənə bilmədi",
                    "Failed to sync provider balances",
                    "Не удалось синхронизировать балансы",
                    "Sağlayıcı bakiyeleri eşitlenemedi",
                )));
                return Ok(());
            }
            ctx.out.ok(&format!(
                "{}: {} (0 {})",
                loc(
                    l,
                    "Yenilənən açar balansı",
                    "Synced key balance(s)",
                    "Синхронизировано ключей",
                    "Eşitlenen anahtar bakiyesi"
                ),
                sync.synced,
                loc(l, "kredit", "credits", "кредитов", "kredi")
            ));
            if !sync.results.is_empty() {
                let cols = vec![
                    Column::new(loc(l, "Açar ID", "Key ID", "ID ключа", "Anahtar ID"), 16, 2),
                    Column::new(
                        loc(l, "Provayder", "Provider", "Провайдер", "Sağlayıcı"),
                        11,
                        1,
                    ),
                    Column::new(loc(l, "Nəticə", "Result", "Итог", "Sonuç"), 8, 1),
                    Column::new(loc(l, "Qalıq", "Remaining", "Остаток", "Kalan"), 14, 1),
                    Column::new(loc(l, "Limit", "Limit", "Лимит", "Limit"), 12, 2),
                    Column::new(loc(l, "Qeyd", "Note", "Примеч.", "Not"), 28, 3),
                ];
                let rows = sync
                    .results
                    .iter()
                    .map(|r| {
                        let unit = r.credits_unit.as_deref().unwrap_or(
                            if r.provider == "apify" {
                                "usd_cents"
                            } else {
                                "credits"
                            },
                        );
                        let rem = match r.remaining {
                            Some(v) => format_quota_amount(v, unit),
                            None => "-".into(),
                        };
                        let lim = match r.limit {
                            Some(v) => format_quota_amount(v, unit),
                            None => "-".into(),
                        };
                        let status_lbl = if r.ok {
                            "OK"
                        } else if r.skipped {
                            loc(l, "ÖTÜR", "SKIP", "ПРОП", "ATLA")
                        } else {
                            loc(l, "XƏTA", "ERR", "ОШИБ", "HATA")
                        };
                        vec![
                            r.key_id.clone(),
                            provider_short_name(&r.provider).to_string(),
                            status_lbl.into(),
                            rem,
                            lim,
                            r.message.clone().unwrap_or_default(),
                        ]
                    })
                    .collect::<Vec<_>>();
                print!("{}", render_responsive(&ctx.out, &cols, &rows));
            }
            Ok(())
        }
        GatewayCmd::Keys { action } => match action {
            GatewayKeysCmd::Ls => {
                let gw = with_auth(ctx, || ctx.api.get_gateway()).await?;
                if ctx.out.json {
                    ctx.out.print_json(&json!({ "keys": gw.keys }));
                    return Ok(());
                }
                print_keys_table(ctx, &gw);
                Ok(())
            }
            GatewayKeysCmd::Add {
                label,
                provider,
                base_url,
                plan,
                limit,
                daily_limit,
                priority,
                scopes,
                reset_period,
                reset_days,
                billing_day,
                auto_reactivate,
                auto_archive,
                auto_unarchive_on_reset,
                standby_hotswap,
                start_archived,
                from_file,
                stdin,
            } => {
                let api_key = prompt::read_secret_source(
                    loc(
                        l,
                        "Bulud API Açarı",
                        "Cloud API Key",
                        "Ключ Облачного API",
                        "Bulut API Anahtarı",
                    ),
                    from_file.as_deref(),
                    stdin,
                    ctx.out.non_interactive,
                )
                .map_err(|e| ApiError::BadRequest(e.to_string()))?;
                let clamped_limit = limit.filter(|&v| v > 0).map(|v| v.clamp(1, 10_000_000));
                let clamped_daily = daily_limit.map(|v| v.clamp(0, 1_000_000));
                let effective_plan = plan.or_else(|| {
                    if clamped_limit.is_some() {
                        Some("custom".to_string())
                    } else {
                        None
                    }
                });
                let initial_status = if start_archived { "archived" } else { "active" };
                let payload = json!({
                    "add_key": {
                        "label": label,
                        "api_key": api_key,
                        "provider": provider,
                        "base_url": base_url,
                        "plan": effective_plan,
                        "monthly_limit": clamped_limit,
                        "daily_limit": clamped_daily,
                        "priority": priority,
                        "initial_status": initial_status,
                        "enabled_capabilities": scopes,
                        "reset_period": reset_period,
                        "reset_interval_days": reset_days.map(|d| d.clamp(1, 365)),
                        "reset_day_of_month": billing_day.map(|d| d.clamp(1, 28)),
                        "auto_reactivate_on_reset": auto_reactivate,
                        "auto_archive_on_exhausted": auto_archive,
                        "auto_unarchive_on_reset": auto_unarchive_on_reset,
                        "auto_unarchive_when_pool_exhausted": standby_hotswap,
                    }
                });
                let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(&format!(
                        "{} ({} {} / {} {})",
                        loc(
                            l,
                            "API açarı əlavə edildi",
                            "API key added",
                            "API-ключ добавлен",
                            "API anahtarı eklendi"
                        ),
                        gw.active_key_count,
                        tr(l, Key::Active),
                        if gw.max_keys > 0 { gw.max_keys } else { 20 },
                        loc(l, "maks", "max", "макс", "maks")
                    ));
                }
                Ok(())
            }
            GatewayKeysCmd::Rm { key_id } => {
                let gw = with_auth(ctx, || {
                    ctx.api.update_gateway(json!({ "remove_key_id": key_id }))
                })
                .await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(loc(
                        l,
                        "API açarı hovuzdan silindi.",
                        "Removed API key from pool.",
                        "API-ключ удалён из пула.",
                        "API anahtarı havuzdan kaldırıldı.",
                    ));
                }
                Ok(())
            }
            GatewayKeysCmd::Pause { key_id } => {
                let gw = with_auth(ctx, || {
                    ctx.api
                        .update_gateway(json!({ "toggle_pause_key_id": key_id }))
                })
                .await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(loc(
                        l,
                        "API açarının pauza vəziyyəti dəyişdirildi.",
                        "Toggled API key pause state.",
                        "Состояние паузы API-ключа переключено.",
                        "API anahtarı duraklatma durumu değiştirildi.",
                    ));
                }
                Ok(())
            }
            GatewayKeysCmd::Archive { key_id } => {
                let gw = with_auth(ctx, || {
                    ctx.api.update_gateway(json!({ "archive_key_id": key_id }))
                })
                .await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(loc(
                        l,
                        "API açarı gözləmə / arxiv növbəsinə köçürüldü.",
                        "API key moved to waiting / archive queue.",
                        "API-ключ перемещён в очередь ожидания / архив.",
                        "API anahtarı bekleme / arşiv kuyruğuna taşındı.",
                    ));
                }
                Ok(())
            }
            GatewayKeysCmd::Unarchive { key_id } => {
                let gw = with_auth(ctx, || {
                    ctx.api.update_gateway(json!({ "unarchive_key_id": key_id }))
                })
                .await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(loc(
                        l,
                        "API açarı arxivdən çıxarıldı və aktiv edildi.",
                        "API key restored from archive to active pool.",
                        "API-ключ восстановлен из архива в активный пул.",
                        "API anahtarı arşivden çıkarılıp aktifleştirildi.",
                    ));
                }
                Ok(())
            }
            GatewayKeysCmd::Reset { key_id, all } => {
                let payload = if all {
                    json!({ "reset_usage": true })
                } else if let Some(kid) = key_id {
                    json!({ "reset_key_id": kid })
                } else {
                    return Err(ApiError::BadRequest(
                        loc(
                            l,
                            "Açar ID göstərin və ya --all seçin",
                            "Specify a key ID or pass --all",
                            "Укажите ID ключа или передайте --all",
                            "Bir anahtar ID belirtin veya --all ekleyin",
                        )
                        .into(),
                    ));
                };
                let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(loc(
                        l,
                        "Kvota sayğacları sıfırlandı.",
                        "Quota counter reset.",
                        "Счётчики квоты сброшены.",
                        "Kota sayaçları sıfırlandı.",
                    ));
                }
                Ok(())
            }
            GatewayKeysCmd::Plan {
                key_id,
                plan,
                limit,
                daily_limit,
                provider,
                base_url,
                label,
                priority,
                scopes,
                clear_scopes,
                reset_period,
                reset_days,
                billing_day,
                auto_reactivate,
                auto_archive,
                auto_unarchive_on_reset,
                standby_hotswap,
                unarchive_in_days,
            } => {
                let clamped_limit = limit.filter(|&v| v > 0).map(|v| v.clamp(1, 10_000_000));
                let clamped_daily = daily_limit.map(|v| v.clamp(0, 1_000_000));
                let auto_unarchive_at = unarchive_in_days.map(|days| {
                    if days == 0 {
                        0_i64
                    } else {
                        let now_ms = SystemTime::now()
                            .duration_since(UNIX_EPOCH)
                            .map(|d| d.as_millis() as i64)
                            .unwrap_or(0);
                        now_ms + (days as i64) * 86_400_000
                    }
                });
                let payload = json!({
                    "update_key_plan": {
                        "id": key_id,
                        "plan": plan,
                        "monthly_limit": clamped_limit,
                        "daily_limit": clamped_daily,
                        "provider": provider,
                        "base_url": base_url,
                        "label": label,
                        "priority": priority.map(|p| p.clamp(0, 100)),
                        "enabled_capabilities": scopes,
                        "clear_capability_filter": clear_scopes,
                        "reset_period": reset_period,
                        "reset_interval_days": reset_days.map(|d| d.clamp(1, 365)),
                        "reset_day_of_month": billing_day.map(|d| d.clamp(1, 28)),
                        "auto_reactivate_on_reset": auto_reactivate,
                        "auto_archive_on_exhausted": auto_archive,
                        "auto_unarchive_on_reset": auto_unarchive_on_reset,
                        "auto_unarchive_at": auto_unarchive_at,
                        "auto_unarchive_when_pool_exhausted": standby_hotswap,
                    }
                });
                let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(loc(
                        l,
                        "API açarı ayarları yeniləndi.",
                        "Updated API key settings.",
                        "Настройки API-ключа обновлены.",
                        "API anahtarı ayarları güncellendi.",
                    ));
                }
                Ok(())
            }
            GatewayKeysCmd::Limit { key_id, limit } => {
                if limit <= 0 {
                    return Err(ApiError::BadRequest(
                        loc(
                            l,
                            "Aylıq limit müsbət ədəd olmalıdır (1..10000000)",
                            "Monthly limit must be a positive integer (1..10000000)",
                            "Месячный лимит должен быть положительным (1..10000000)",
                            "Aylık limit pozitif tam sayı olmalıdır (1..10000000)",
                        )
                        .into(),
                    ));
                }
                let clamped = limit.clamp(1, 10_000_000);
                let payload = json!({
                    "update_key_plan": {
                        "id": key_id,
                        "monthly_limit": clamped,
                    }
                });
                let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(&format!(
                        "{}: {}",
                        loc(
                            l,
                            "API açarının aylıq limiti yeniləndi",
                            "Updated API key monthly limit",
                            "Месячный лимит API-ключа обновлён",
                            "API anahtarı aylık limiti güncellendi"
                        ),
                        clamped
                    ));
                }
                Ok(())
            }
            GatewayKeysCmd::DailyLimit { key_id, limit } => {
                let clamped = limit.clamp(0, 1_000_000);
                let payload = json!({
                    "update_key_plan": {
                        "id": key_id,
                        "daily_limit": clamped,
                    }
                });
                let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    let val_str = if clamped == 0 {
                        loc(l, "Limitsiz", "Unlimited", "Без лимита", "Sınırsız").to_string()
                    } else {
                        clamped.to_string()
                    };
                    ctx.out.ok(&format!(
                        "{}: {}",
                        loc(
                            l,
                            "API açarının gündəlik limiti yeniləndi",
                            "Updated API key daily limit",
                            "Дневной лимит API-ключа обновлён",
                            "API anahtarı günlük limiti güncellendi"
                        ),
                        val_str
                    ));
                }
                Ok(())
            }
            GatewayKeysCmd::Priority { key_id, priority } => {
                let clamped = priority.clamp(0, 100);
                let payload = json!({
                    "update_key_priority": { "id": key_id, "priority": clamped }
                });
                let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(&format!(
                        "{}: {}",
                        loc(
                            l,
                            "API açarı prioriteti yeniləndi",
                            "Updated API key priority",
                            "Приоритет API-ключа обновлён",
                            "API anahtarı önceliği güncellendi"
                        ),
                        clamped
                    ));
                }
                Ok(())
            }
            GatewayKeysCmd::Clear { yes } => {
                let confirmed = prompt::confirm(
                    loc(
                        l,
                        "Bulud API hovuzundakı BÜTÜN açarlar silinsin?",
                        "Remove ALL API keys from the Cloud API pool?",
                        "Удалить ВСЕ API-ключи из пула?",
                        "Bulut API havuzundaki TÜM anahtarlar kaldırılsın mı?",
                    ),
                    yes,
                    ctx.out.non_interactive,
                )
                .map_err(|e| ApiError::BadRequest(e.to_string()))?;
                if !confirmed {
                    return Ok(());
                }
                let gw = with_auth(ctx, || {
                    ctx.api.update_gateway(json!({ "clear_api_key": true }))
                })
                .await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(loc(
                        l,
                        "Bütün API açarları təmizləndi.",
                        "All API keys cleared.",
                        "Все API-ключи очищены.",
                        "Tüm API anahtarları temizlendi.",
                    ));
                }
                Ok(())
            }
        },
        GatewayCmd::Test { probe, key, live } => {
            let sp = spinner(
                &ctx.out,
                if live {
                    loc(
                        l,
                        "Canlı Bulud API profil testi aparılır...",
                        "Running live Cloud API profile probe...",
                        "Выполняется живой тест профиля Облачного API...",
                        "Canlı Bulut API profil testi yapılıyor...",
                    )
                } else {
                    loc(
                        l,
                        "Bulud API bağlantısı yoxlanılır (dəstəklənənlərdə 0 kredit)...",
                        "Testing Cloud API connection (0-credit where supported)...",
                        "Проверка Облачного API (0 кредитов где поддерживается)...",
                        "Bulut API bağlantısı test ediliyor (desteklenenlerde 0 kredi)...",
                    )
                },
            );
            let res = with_auth(ctx, || {
                ctx.api.test_gateway(probe.as_deref(), key.as_deref(), live)
            })
            .await;
            sp.finish_and_clear();
            let (report, gw) = res?;
            if ctx.out.json {
                ctx.out.print_json(&json!({ "result": report, "gateway": gw }));
                return Ok(());
            }
            if report.ok {
                let prov = report
                    .provider
                    .as_deref()
                    .map(provider_short_name)
                    .unwrap_or("Cloud API");
                let zero_tag = if report.zero_credit {
                    loc(l, " · 0 kredit", " · 0-credit", " · 0 кред.", " · 0 kredi")
                } else {
                    ""
                };
                let rem_tag = report
                    .remote_remaining
                    .map(|r| {
                        format!(
                            " · {} {}",
                            loc(l, "qalıq", "remaining", "осталось", "kalan"),
                            r
                        )
                    })
                    .unwrap_or_default();
                ctx.out.ok(&format!(
                    "{} {} (HTTP {} · {} ms{}{})",
                    prov,
                    loc(l, "əlçatandır", "reachable", "доступен", "erişilebilir"),
                    report.http_code,
                    report.latency_ms,
                    zero_tag,
                    rem_tag
                ));
            } else {
                ctx.out.err(&format!(
                    "{}: {}",
                    loc(
                        l,
                        "Bulud API testi uğursuz oldu",
                        "Cloud API test failed",
                        "Тест Облачного API не удался",
                        "Bulut API testi başarısız oldu"
                    ),
                    report.message.as_deref().unwrap_or(&report.status)
                ));
            }
            Ok(())
        }
    }
}

pub fn provider_short_name(id: &str) -> &'static str {
    match id.trim().to_ascii_lowercase().as_str() {
        "apish" => "API.SH",
        "extracto" => "Extracto",
        "hasdata" => "HasData",
        "apify" => "Apify",
        "custom" => "Custom",
        _ => "ScraperAPI",
    }
}

pub fn provider_signup_url_fallback(id: &str) -> &'static str {
    match id.trim().to_ascii_lowercase().as_str() {
        "apish" => "https://app.api.sh/signup",
        "extracto" => "https://extracto.cloud/api",
        "hasdata" => "https://app.hasdata.com/sign-up",
        "apify" => "https://console.apify.com/sign-up",
        "scraperapi" => "https://scraperapi.to",
        _ => "",
    }
}

pub fn format_quota_amount(amount: i64, unit: &str) -> String {
    if unit == "usd_cents" {
        format!("${:.2}", (amount as f64) / 100.0)
    } else {
        amount.to_string()
    }
}

fn print_gateway_overview(ctx: &AppCtx, gw: &GatewaySnapshot) {
    let l = ctx.lang;
    ctx.out.section(tr(l, Key::NavGateway));
    ctx.out.kv(
        tr(l, Key::Status),
        if gw.is_operational {
            tr(l, Key::Ready)
        } else {
            tr(l, Key::Off)
        },
    );
    ctx.out.kv(
        loc(l, "Marşrut Rejimi", "Routing Mode", "Режим маршрута", "Yönlendirme Modu"),
        t_gateway_mode(l, &gw.mode),
    );
    let max_keys = if gw.max_keys > 0 { gw.max_keys } else { 20 };
    let daily_note = if gw.daily_limited_key_count > 0 {
        format!(
            " · {} {}",
            gw.daily_limited_key_count,
            loc(l, "günlük limit", "daily cap", "дн. лимит", "günlük limit")
        )
    } else {
        String::new()
    };
    let archived_note = if gw.archived_key_count > 0 {
        format!(
            " · {} {}",
            gw.archived_key_count,
            loc(l, "arxivdə", "archived", "в архиве", "arşivde")
        )
    } else {
        String::new()
    };
    ctx.out.kv(
        loc(l, "Açar Hovuzu", "Key Pool", "Пул ключей", "Anahtar Havuzu"),
        &format!(
            "{} {} · {} {} · {} {}{}{} ({}/{} {})",
            gw.active_key_count,
            tr(l, Key::Active),
            gw.paused_key_count,
            tr(l, Key::Paused),
            gw.exhausted_key_count,
            loc(l, "limit dolub", "full", "исчерп.", "dolu"),
            daily_note,
            archived_note,
            gw.keys.len(),
            max_keys,
            loc(l, "maks", "max", "макс", "maks")
        ),
    );
    let ratio = if gw.monthly_limit > 0 {
        gw.monthly_used as f64 / gw.monthly_limit as f64
    } else {
        0.0
    };
    ctx.out.kv(
        loc(l, "Aylıq Kvota", "Monthly Quota", "Месячная квота", "Aylık Kota"),
        &format!(
            "{} {} / {} ({})",
            render_bar(ratio, 18, ctx.out.caps.unicode),
            gw.monthly_used,
            gw.monthly_limit,
            gw.usage_month
        ),
    );
    let mut scopes = Vec::new();
    if gw.features.stories {
        scopes.push(t_capability(l, "stories"));
    }
    if gw.features.comments {
        scopes.push(t_capability(l, "comments"));
    }
    if gw.features.profiles {
        scopes.push(t_capability(l, "profiles"));
    }
    if gw.features.posts {
        scopes.push(t_capability(l, "posts"));
    }
    if gw.features.audience {
        scopes.push(t_capability(l, "audience"));
    }
    let scopes_str = scopes.join(", ");
    ctx.out.kv(
        tr(l, Key::GatewayScopes),
        if scopes.is_empty() {
            tr(l, Key::Off)
        } else {
            &scopes_str
        },
    );
    ctx.out.kv(
        tr(l, Key::GatewayEndpoint),
        if gw.base_url.trim().is_empty() {
            tr(l, Key::NotSet)
        } else {
            gw.base_url.as_str()
        },
    );
    print_capability_coverage(ctx, gw);
    print_keys_table(ctx, gw);
}

fn print_capability_coverage(ctx: &AppCtx, gw: &GatewaySnapshot) {
    let l = ctx.lang;
    if gw.capability_coverage.is_empty() {
        return;
    }
    let items: Vec<String> = gw
        .capability_coverage
        .iter()
        .map(|(cap, entry)| {
            let cap_lbl = t_capability(l, cap);
            if entry.covered {
                let provs = entry
                    .active_providers
                    .iter()
                    .map(|p| provider_short_name(p))
                    .collect::<Vec<_>>()
                    .join("+");
                format!("{}:[{}]", cap_lbl, provs)
            } else {
                format!("{}:[-]", cap_lbl)
            }
        })
        .collect();
    ctx.out.kv(tr(l, Key::GatewayCoverage), &items.join("  "));
}

fn print_providers_catalog(ctx: &AppCtx, gw: &GatewaySnapshot) {
    let l = ctx.lang;
    ctx.out.section(tr(l, Key::GatewayProviders));
    if gw.providers_catalog.is_empty() {
        ctx.out.warn(loc(
            l,
            "Xidmətdən provayder kataloqu alınmadı.",
            "No provider catalog returned by daemon.",
            "Служба не вернула каталог провайдеров.",
            "Servis sağlayıcı kataloğu döndürmedi.",
        ));
        return;
    }
    let cols = vec![
        Column::new("ID", 11, 1),
        Column::new(
            loc(l, "Provayder", "Provider", "Провайдер", "Sağlayıcı"),
            12,
            1,
        ),
        Column::new(
            loc(l, "Pulsuz Kvota", "Free Quota", "Беспл. квота", "Ücretsiz Kota"),
            12,
            1,
        ),
        Column::new(
            loc(l, "0-Kr Balans", "0-Cr Sync", "0-Кр Баланс", "0-Kr Bakiye"),
            11,
            2,
        ),
        Column::new(
            loc(l, "İstifadə Sahələri", "Capabilities", "Возможности", "Kullanım Alanları"),
            30,
            2,
        ),
        Column::new(
            loc(l, "Açar Alma Linki", "Get API Key URL", "Ссылка регистрации", "Anahtar Alma Linki"),
            30,
            2,
        ),
    ];
    let rows = gw
        .providers_catalog
        .iter()
        .map(|p| {
            let caps = p
                .capabilities
                .iter()
                .map(|c| t_capability(l, c))
                .collect::<Vec<_>>()
                .join(", ");
            let url = if !p.signup_url.trim().is_empty() {
                p.signup_url.clone()
            } else {
                provider_signup_url_fallback(&p.id).to_string()
            };
            vec![
                p.id.clone(),
                p.name.clone(),
                format_quota_amount(p.free_limit, &p.credits_unit),
                t_yes_no(l, p.supports_zero_credit_sync).into(),
                caps,
                if url.is_empty() { "-".into() } else { url },
            ]
        })
        .collect::<Vec<_>>();
    print!("{}", render_responsive(&ctx.out, &cols, &rows));
}

fn print_keys_table(ctx: &AppCtx, gw: &GatewaySnapshot) {
    let l = ctx.lang;
    if gw.keys.is_empty() {
        ctx.out.warn(tr(l, Key::EmptyGatewayKeys));
        return;
    }
    ctx.out.section(loc(
        l,
        "API Açar Hovuzu",
        "API Key Pool",
        "Пул API-ключей",
        "API Anahtar Havuzu",
    ));
    let cols = vec![
        Column::new(loc(l, "Ad", "Label", "Метка", "Etiket"), 14, 1),
        Column::new(
            loc(l, "Provayder", "Provider", "Провайдер", "Sağlayıcı"),
            10,
            1,
        ),
        Column::new(loc(l, "Açar", "Key", "Ключ", "Anahtar"), 10, 1),
        Column::new(loc(l, "Prio", "Prio", "Приор", "Önc."), 5, 2),
        Column::new(
            loc(l, "Aylıq / Canlı", "Monthly / Live", "Месяц / Баланс", "Aylık / Canlı"),
            22,
            1,
        ),
        Column::new(loc(l, "Günlük", "Daily", "День", "Günlük"), 11, 2),
        Column::new(loc(l, "Yeniləmə / Sahə", "Schedule / Scopes", "Сброс / Обл.", "Yenileme / Alan"), 18, 2),
        Column::new(tr(l, Key::Status), 13, 1),
        Column::new("ID", 16, 3),
    ];
    let rows = gw
        .keys
        .iter()
        .map(|k| {
            let r = if k.monthly_limit > 0 {
                k.monthly_used as f64 / k.monthly_limit as f64
            } else {
                0.0
            };
            let unit = if k.credits_unit.is_empty() {
                "calls"
            } else {
                k.credits_unit.as_str()
            };
            let rem_lbl = loc(l, "qalıq", "rem", "ост", "kal");
            let quota_str = match k.remote_remaining {
                Some(rem) => format!(
                    "{} {}/{} ({} {})",
                    render_bar(r, 6, ctx.out.caps.unicode),
                    format_quota_amount(k.monthly_used, unit),
                    format_quota_amount(k.monthly_limit, unit),
                    rem_lbl,
                    format_quota_amount(rem, unit)
                ),
                None => format!(
                    "{} {}/{}",
                    render_bar(r, 6, ctx.out.caps.unicode),
                    format_quota_amount(k.monthly_used, unit),
                    format_quota_amount(k.monthly_limit, unit)
                ),
            };
            let daily_str = if k.daily_limit > 0 {
                format!("{}/{}", k.daily_used, k.daily_limit)
            } else if k.daily_used > 0 {
                format!("{}/∞", k.daily_used)
            } else {
                "∞".into()
            };
            let prio_str = if k.priority > 0 {
                format!("P{}", k.priority)
            } else {
                loc(l, "avto", "auto", "авто", "oto").into()
            };
            let period_tag = match k.reset_period.as_str() {
                "every_n_days" => format!("{}d", k.reset_interval_days.max(1)),
                "weekly" => "7d".into(),
                "daily" => "1d".into(),
                "manual" => "manual".into(),
                _ => format!("m:{}", k.reset_day_of_month.clamp(1, 28)),
            };
            let scope_tag = match &k.enabled_capabilities {
                Some(caps) if !caps.is_empty() => format!(" · {}sc", caps.len()),
                _ => String::new(),
            };
            let swap_tag = if k.auto_unarchive_when_pool_exhausted {
                " · ⚡"
            } else {
                ""
            };
            let schedule_str = format!("{}{}{}", period_tag, scope_tag, swap_tag);
            vec![
                k.label.clone(),
                provider_short_name(&k.provider).to_string(),
                k.key_masked.clone(),
                prio_str,
                quota_str,
                daily_str,
                schedule_str,
                t_gateway_status(l, &k.status, k.is_daily_limit_reached).into(),
                k.id.clone(),
            ]
        })
        .collect::<Vec<_>>();
    print!("{}", render_responsive(&ctx.out, &cols, &rows));
}
