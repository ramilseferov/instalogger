use ratatui::style::Style;
use serde_json::json;
use tokio::sync::mpsc;

use crate::api::dto::DevLogEntry;
use crate::api::ws::{spawn_ws_listener, WsEvent};
use crate::api::ApiError;
use crate::cli::LogsCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{loc, tr, Key};
use crate::output::prompt;
use crate::theme::ansi_wrap;

pub async fn run(ctx: &AppCtx, action: LogsCmd) -> Result<(), ApiError> {
    let l = ctx.lang;
    match action {
        LogsCmd::Show {
            level,
            tag,
            search,
            limit,
        } => {
            let resp = with_auth(ctx, || {
                ctx.api.get_dev_logs(
                    level.as_deref(),
                    tag.as_deref(),
                    search.as_deref(),
                    Some(limit),
                )
            })
            .await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
                return Ok(());
            }
            ctx.out.section(&format!(
                "{} · {} ({}: {}, min: {})",
                loc(l, "Diaqnostik Loglar", "Diagnostic Logs", "Диагностические логи", "Tanılama Günlükleri"),
                resp.logs.len(),
                loc(l, "limit", "cap", "лимит", "limit"),
                if resp.config.max_entries == 0 {
                    loc(l, "limitsiz", "unlimited", "без лимита", "sınırsız").to_string()
                } else {
                    resp.config.max_entries.to_string()
                },
                resp.config.min_level
            ));
            if resp.logs.is_empty() {
                ctx.out.warn(tr(ctx.lang, Key::EmptyLogs));
                return Ok(());
            }
            for e in &resp.logs {
                print_log_line(ctx, e);
            }
            Ok(())
        }
        LogsCmd::Follow { level, tag } => {
            let initial = with_auth(ctx, || {
                ctx.api
                    .get_dev_logs(level.as_deref(), tag.as_deref(), None, Some(30))
            })
            .await?;
            for e in &initial.logs {
                if ctx.out.json {
                    println!("{}", serde_json::to_string(e).unwrap_or_default());
                } else {
                    print_log_line(ctx, e);
                }
            }
            let (tx, mut rx) = mpsc::channel(256);
            let handle = spawn_ws_listener(ctx.api.clone(), tx);
            loop {
                tokio::select! {
                    ev = rx.recv() => {
                        let Some(ev) = ev else { break };
                        if let WsEvent::DevLog(entry) = ev {
                            if let Some(ref lvl) = level {
                                if !entry.level.eq_ignore_ascii_case(lvl) { continue; }
                            }
                            if let Some(ref tg) = tag {
                                if !entry.tag.eq_ignore_ascii_case(tg) { continue; }
                            }
                            if ctx.out.json {
                                println!("{}", serde_json::to_string(&entry).unwrap_or_default());
                            } else {
                                print_log_line(ctx, &entry);
                            }
                        }
                    }
                    _ = tokio::signal::ctrl_c() => {
                        break;
                    }
                }
            }
            handle.abort();
            Ok(())
        }
        LogsCmd::Config {
            max_entries,
            min_level,
        } => {
            let resp = with_auth(ctx, || {
                ctx.api
                    .update_dev_logs_config(max_entries, min_level.as_deref())
            })
            .await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(loc(l, "Log qeydiyyat ayarları yeniləndi.", "Updated log capture settings.", "Настройки логирования обновлены.", "Günlük kayıt ayarları güncellendi."));
            }
            Ok(())
        }
        LogsCmd::Export {
            format,
            level,
            tag,
            search,
            out,
        } => {
            let body = with_auth(ctx, || {
                ctx.api.export_dev_logs(
                    &format,
                    level.as_deref(),
                    tag.as_deref(),
                    search.as_deref(),
                )
            })
            .await?;
            if let Some(path) = out {
                std::fs::write(&path, &body)
                    .map_err(|e| ApiError::Server(format!("Write {:?}: {}", path, e)))?;
                if ctx.out.json {
                    ctx.out.print_json(&json!({ "saved_to": path, "bytes": body.len() }));
                } else {
                    ctx.out.ok(&format!(
                        "{} {:?}",
                        loc(l, "Loglar ixrac edildi:", "Exported logs to", "Логи сохранены в", "Günlükler dışa aktarıldı:"),
                        path
                    ));
                }
            } else {
                print!("{}", body);
            }
            Ok(())
        }
        LogsCmd::Clear { yes } => {
            let confirmed = prompt::confirm(
                loc(l, "Bütün diaqnostik loglar təmizlənsin?", "Clear all diagnostic logs?", "Очистить все диагностические логи?", "Tüm tanılama günlükleri temizlensin mi?"),
                yes,
                ctx.out.non_interactive,
            )
            .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            if !confirmed {
                return Ok(());
            }
            let resp = with_auth(ctx, || ctx.api.clear_dev_logs()).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(loc(l, "Diaqnostik loglar təmizləndi.", "Diagnostic logs cleared.", "Диагностические логи очищены.", "Tanılama günlükleri temizlendi."));
            }
            Ok(())
        }
    }
}

fn print_log_line(ctx: &AppCtx, e: &DevLogEntry) {
    let ts = e.timestamp.get(11..19).unwrap_or(&e.timestamp);
    let p = ctx.out.palette();
    let lvl_color = match e.level.as_str() {
        "E" => p.danger,
        "W" => p.warning,
        "D" => p.text_muted,
        _ => p.success,
    };
    if ctx.out.caps.ansi_enabled() {
        println!(
            "  {} {} {} {}",
            ansi_wrap(ts, p.style_muted()),
            ansi_wrap(&format!("[{}]", e.level), Style::default().fg(lvl_color)),
            ansi_wrap(&format!("{:<13}", e.tag), Style::default().fg(p.accent)),
            e.message
        );
    } else {
        println!("  {} [{}] {:<13} {}", ts, e.level, e.tag, e.message);
    }
}
