use serde_json::json;

use crate::api::dto::GatewaySnapshot;
use crate::api::ApiError;
use crate::cli::{GatewayCmd, GatewayKeysCmd};
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{tr, Key};
use crate::output::progress::spinner;
use crate::output::prompt;
use crate::output::render_bar;
use crate::output::table::{render_responsive, Column};

pub async fn run(ctx: &AppCtx, action: GatewayCmd) -> Result<(), ApiError> {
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
                ctx.out.ok(&format!("Cloud API routing mode: {}", gw.mode));
            }
            Ok(())
        }
        GatewayCmd::Plan { plan } => {
            let gw = with_auth(ctx, || ctx.api.update_gateway(json!({ "plan": plan }))).await?;
            if ctx.out.json {
                ctx.out.print_json(&gw);
            } else {
                ctx.out.ok(&format!("Default plan updated to {}", gw.plan));
            }
            Ok(())
        }
        GatewayCmd::Endpoint { url } => {
            let value = if url.eq_ignore_ascii_case("default") {
                ""
            } else {
                url.as_str()
            };
            let gw = with_auth(ctx, || {
                ctx.api.update_gateway(json!({ "base_url": value }))
            })
            .await?;
            if ctx.out.json {
                ctx.out.print_json(&gw);
            } else {
                ctx.out.ok(&format!("Gateway endpoint: {}", gw.base_url));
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
                ctx.out.ok("Updated Cloud API feature scopes.");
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
            let sp = spinner(&ctx.out, "Syncing live provider balances (0-credit)...");
            let res = with_auth(ctx, || ctx.api.sync_gateway_quotas(key.as_deref())).await;
            sp.finish_and_clear();
            let sync = res?;
            if ctx.out.json {
                ctx.out.print_json(&sync);
                return Ok(());
            }
            if sync.status == "error" {
                ctx.out.err(
                    sync.message
                        .as_deref()
                        .unwrap_or("Failed to sync provider balances"),
                );
                return Ok(());
            }
            ctx.out.ok(&format!("Synced {} key balance(s) with 0 credits used.", sync.synced));
            if !sync.results.is_empty() {
                let cols = vec![
                    Column::new("Key ID", 16, 2),
                    Column::new("Provider", 11, 1),
                    Column::new("Result", 8, 1),
                    Column::new("Remaining", 14, 1),
                    Column::new("Limit", 12, 2),
                    Column::new("Note", 28, 3),
                ];
                let rows = sync
                    .results
                    .iter()
                    .map(|r| {
                        let unit = r.credits_unit.as_deref().unwrap_or(
                            if r.provider == "apify" { "usd_cents" } else { "credits" },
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
                            "SKIP"
                        } else {
                            "ERR"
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
                priority,
                from_file,
                stdin,
            } => {
                let api_key = prompt::read_secret_source(
                    "Cloud API Key",
                    from_file.as_deref(),
                    stdin,
                    ctx.out.non_interactive,
                )
                .map_err(|e| ApiError::BadRequest(e.to_string()))?;
                let clamped_limit = limit.filter(|&v| v > 0).map(|v| v.clamp(1, 10_000_000));
                let effective_plan = plan.or_else(|| {
                    if clamped_limit.is_some() {
                        Some("custom".to_string())
                    } else {
                        None
                    }
                });
                let payload = json!({
                    "add_key": {
                        "label": label,
                        "api_key": api_key,
                        "provider": provider,
                        "base_url": base_url,
                        "plan": effective_plan,
                        "monthly_limit": clamped_limit,
                        "priority": priority,
                    }
                });
                let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(&format!(
                        "API key added ({} active / {} max in pool)",
                        gw.active_key_count,
                        if gw.max_keys > 0 { gw.max_keys } else { 20 }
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
                    ctx.out.ok("Removed API key from pool.");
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
                    ctx.out.ok("Toggled API key pause state.");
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
                        "Specify a key ID or pass --all".into(),
                    ));
                };
                let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok("Quota counter reset.");
                }
                Ok(())
            }
            GatewayKeysCmd::Plan {
                key_id,
                plan,
                limit,
                label,
                priority,
            } => {
                let clamped_limit = limit.filter(|&v| v > 0).map(|v| v.clamp(1, 10_000_000));
                let payload = json!({
                    "update_key_plan": {
                        "id": key_id,
                        "plan": plan,
                        "monthly_limit": clamped_limit,
                        "label": label,
                        "priority": priority.map(|p| p.clamp(0, 100)),
                    }
                });
                let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok("Updated API key settings.");
                }
                Ok(())
            }
            GatewayKeysCmd::Limit { key_id, limit } => {
                if limit <= 0 {
                    return Err(ApiError::BadRequest(
                        "Monthly limit must be a positive integer (1..10000000)".into(),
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
                    ctx.out.ok(&format!("Updated API key monthly limit to {}.", clamped));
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
                    ctx.out.ok(&format!("Updated API key priority to {}.", clamped));
                }
                Ok(())
            }
            GatewayKeysCmd::Clear { yes } => {
                let confirmed = prompt::confirm(
                    "Remove ALL API keys from the Cloud API pool?",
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
                    ctx.out.ok("All API keys cleared.");
                }
                Ok(())
            }
        },
        GatewayCmd::Test { probe, key, live } => {
            let sp = spinner(
                &ctx.out,
                if live {
                    "Running live Cloud API profile probe..."
                } else {
                    "Testing Cloud API connection (0-credit where supported)..."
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
                let zero_tag = if report.zero_credit { " · 0-credit" } else { "" };
                let rem_tag = report
                    .remote_remaining
                    .map(|r| format!(" · remaining {}", r))
                    .unwrap_or_default();
                ctx.out.ok(&format!(
                    "{} reachable (HTTP {} · {} ms{}{})",
                    prov, report.http_code, report.latency_ms, zero_tag, rem_tag
                ));
            } else {
                ctx.out.err(&format!(
                    "Cloud API test failed: {}",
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

pub fn format_quota_amount(amount: i64, unit: &str) -> String {
    if unit == "usd_cents" {
        format!("${:.2}", (amount as f64) / 100.0)
    } else {
        amount.to_string()
    }
}

fn print_gateway_overview(ctx: &AppCtx, gw: &GatewaySnapshot) {
    ctx.out.section("Cloud API Gateway");
    ctx.out.kv(
        "Status",
        if gw.is_operational {
            tr(ctx.lang, Key::Ready)
        } else {
            tr(ctx.lang, Key::Off)
        },
    );
    ctx.out.kv("Routing Mode", &gw.mode);
    let max_keys = if gw.max_keys > 0 { gw.max_keys } else { 20 };
    ctx.out.kv(
        "Key Pool",
        &format!(
            "{} active · {} paused · {} full ({}/{} max)",
            gw.active_key_count,
            gw.paused_key_count,
            gw.exhausted_key_count,
            gw.keys.len(),
            max_keys
        ),
    );
    let ratio = if gw.monthly_limit > 0 {
        gw.monthly_used as f64 / gw.monthly_limit as f64
    } else {
        0.0
    };
    ctx.out.kv(
        "Monthly Quota",
        &format!(
            "{} {} / {} ({})",
            render_bar(ratio, 18, ctx.out.caps.unicode),
            gw.monthly_used,
            gw.monthly_limit,
            gw.usage_month
        ),
    );
    let mut scopes = Vec::new();
    if gw.features.stories { scopes.push("Stories"); }
    if gw.features.comments { scopes.push("Comments"); }
    if gw.features.profiles { scopes.push("Profiles"); }
    if gw.features.posts { scopes.push("Posts"); }
    if gw.features.audience { scopes.push("Audience"); }
    ctx.out.kv("Enabled Scopes", &scopes.join(", "));
    ctx.out.kv("Default Endpoint", &gw.base_url);
    print_capability_coverage(ctx, gw);
    print_keys_table(ctx, gw);
}

fn print_capability_coverage(ctx: &AppCtx, gw: &GatewaySnapshot) {
    if gw.capability_coverage.is_empty() {
        return;
    }
    let items: Vec<String> = gw
        .capability_coverage
        .iter()
        .map(|(cap, entry)| {
            if entry.covered {
                let provs = entry
                    .active_providers
                    .iter()
                    .map(|p| provider_short_name(p))
                    .collect::<Vec<_>>()
                    .join("+");
                format!("{}:[{}]", cap, provs)
            } else {
                format!("{}:[-]", cap)
            }
        })
        .collect();
    ctx.out.kv(tr(ctx.lang, Key::GatewayCoverage), &items.join("  "));
}

fn print_providers_catalog(ctx: &AppCtx, gw: &GatewaySnapshot) {
    ctx.out.section(tr(ctx.lang, Key::GatewayProviders));
    if gw.providers_catalog.is_empty() {
        ctx.out.warn("No provider catalog returned by daemon.");
        return;
    }
    let cols = vec![
        Column::new("ID", 11, 1),
        Column::new("Provider", 12, 1),
        Column::new("Free Quota", 12, 1),
        Column::new("0-Cr Sync", 9, 2),
        Column::new("Capabilities", 32, 2),
        Column::new("Notes", 24, 3),
    ];
    let rows = gw
        .providers_catalog
        .iter()
        .map(|p| {
            vec![
                p.id.clone(),
                p.name.clone(),
                format_quota_amount(p.free_limit, &p.credits_unit),
                if p.supports_zero_credit_sync { "yes".into() } else { "no".into() },
                p.capabilities.join(", "),
                p.cost_note.clone(),
            ]
        })
        .collect::<Vec<_>>();
    print!("{}", render_responsive(&ctx.out, &cols, &rows));
}

fn print_keys_table(ctx: &AppCtx, gw: &GatewaySnapshot) {
    if gw.keys.is_empty() {
        ctx.out.warn(tr(ctx.lang, Key::EmptyGatewayKeys));
        return;
    }
    ctx.out.section("API Key Pool");
    let cols = vec![
        Column::new("Label", 14, 1),
        Column::new("Provider", 10, 1),
        Column::new("Key", 10, 1),
        Column::new("Prio", 4, 2),
        Column::new("Quota / Live", 22, 1),
        Column::new("Status", 12, 1),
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
            let quota_str = match k.remote_remaining {
                Some(rem) => format!(
                    "{} {}/{} (rem {})",
                    render_bar(r, 6, ctx.out.caps.unicode),
                    format_quota_amount(k.monthly_used, unit),
                    format_quota_amount(k.monthly_limit, unit),
                    format_quota_amount(rem, unit)
                ),
                None => format!(
                    "{} {}/{}",
                    render_bar(r, 6, ctx.out.caps.unicode),
                    format_quota_amount(k.monthly_used, unit),
                    format_quota_amount(k.monthly_limit, unit)
                ),
            };
            let prio_str = if k.priority > 0 {
                format!("P{}", k.priority)
            } else {
                "auto".into()
            };
            vec![
                k.label.clone(),
                provider_short_name(&k.provider).to_string(),
                k.key_masked.clone(),
                prio_str,
                quota_str,
                k.status.clone(),
                k.id.clone(),
            ]
        })
        .collect::<Vec<_>>();
    print!("{}", render_responsive(&ctx.out, &cols, &rows));
}
