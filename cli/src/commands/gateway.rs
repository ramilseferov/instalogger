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
                plan,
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
                let payload = json!({
                    "add_key": {
                        "label": label,
                        "api_key": api_key,
                        "plan": plan,
                    }
                });
                let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok(&format!(
                        "API key added ({} active in pool)",
                        gw.active_key_count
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
            GatewayKeysCmd::Plan { key_id, plan } => {
                let payload = json!({
                    "update_key_plan": { "id": key_id, "plan": plan }
                });
                let gw = with_auth(ctx, || ctx.api.update_gateway(payload.clone())).await?;
                if ctx.out.json {
                    ctx.out.print_json(&gw);
                } else {
                    ctx.out.ok("Updated API key plan.");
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
        GatewayCmd::Test { probe, key } => {
            let sp = spinner(&ctx.out, "Testing Cloud API connection...");
            let res = with_auth(ctx, || {
                ctx.api.test_gateway(probe.as_deref(), key.as_deref())
            })
            .await;
            sp.finish_and_clear();
            let (report, gw) = res?;
            if ctx.out.json {
                ctx.out.print_json(&json!({ "result": report, "gateway": gw }));
                return Ok(());
            }
            if report.ok {
                ctx.out.ok(&format!(
                    "Cloud API reachable (HTTP {} · {} ms)",
                    report.http_code, report.latency_ms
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
    ctx.out.kv(
        "Key Pool",
        &format!(
            "{} active · {} paused · {} full ({} total)",
            gw.active_key_count,
            gw.paused_key_count,
            gw.exhausted_key_count,
            gw.keys.len()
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
    ctx.out.kv("Endpoint", &gw.base_url);
    print_keys_table(ctx, gw);
}

fn print_keys_table(ctx: &AppCtx, gw: &GatewaySnapshot) {
    if gw.keys.is_empty() {
        ctx.out.warn(tr(ctx.lang, Key::EmptyGatewayKeys));
        return;
    }
    ctx.out.section("API Key Pool");
    let cols = vec![
        Column::new("Label", 14, 1),
        Column::new("Key", 10, 1),
        Column::new("Plan", 6, 2),
        Column::new("Quota", 18, 1),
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
            vec![
                k.label.clone(),
                k.key_masked.clone(),
                k.plan.clone(),
                format!(
                    "{} {}/{}",
                    render_bar(r, 8, ctx.out.caps.unicode),
                    k.monthly_used,
                    k.monthly_limit
                ),
                k.status.clone(),
                k.id.clone(),
            ]
        })
        .collect::<Vec<_>>();
    print!("{}", render_responsive(&ctx.out, &cols, &rows));
}
