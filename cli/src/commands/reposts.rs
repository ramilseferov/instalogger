use serde_json::json;

use crate::api::ApiError;
use crate::cli::RepostsCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{tr, Key};
use crate::output::progress::spinner;
use crate::output::table::{render_responsive, Column};
use crate::output::{format_bytes, render_bar};

pub async fn run(ctx: &AppCtx, action: RepostsCmd) -> Result<(), ApiError> {
    match action {
        RepostsCmd::Ls { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let list = with_auth(ctx, || ctx.api.list_reposts(&t.id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&json!({ "reposts": list }));
                return Ok(());
            }
            ctx.out
                .section(&format!("Reposts · @{} ({})", t.username, list.len()));
            if list.is_empty() {
                ctx.out.warn(tr(ctx.lang, Key::EmptyReposts));
                return Ok(());
            }
            let cols = vec![
                Column::new("Author", 16, 1),
                Column::new("Code", 12, 1),
                Column::new("Source", 13, 1),
                Column::new("Type", 8, 2),
                Column::new("State", 9, 2),
                Column::new("ID", 14, 3),
            ];
            let rows = list
                .iter()
                .map(|r| {
                    let src = match r.quick_source.as_str() {
                        "own_archive" => "Own Archive",
                        "cross_archive" => "Cross Archive",
                        "repost_cache" => "Cached",
                        _ => "Online",
                    };
                    vec![
                        format!("@{}", r.original_author_username),
                        r.original_shortcode.clone(),
                        src.to_string(),
                        r.media_type.clone(),
                        if r.is_vanished { "Removed" } else { "Live" }.to_string(),
                        r.id.clone(),
                    ]
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
        RepostsCmd::Sync { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let sp = spinner(&ctx.out, &format!("Syncing reposts for @{}...", t.username));
            let resp = with_auth(ctx, || ctx.api.sync_reposts(&t.id)).await;
            sp.finish_and_clear();
            let resp = resp?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                let count = resp
                    .get("synced_count")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(0);
                ctx.out
                    .ok(&format!("Synced {} reposts for @{}", count, t.username));
            }
            Ok(())
        }
        RepostsCmd::Open { target, repost_id } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let sp = spinner(&ctx.out, "Resolving repost media...");
            let resp = with_auth(ctx, || ctx.api.open_repost(&t.id, &repost_id)).await;
            sp.finish_and_clear();
            let resp = resp?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
                return Ok(());
            }
            let src = resp
                .get("source")
                .and_then(|v| v.as_str())
                .unwrap_or("unknown");
            let url = resp
                .get("media_url")
                .and_then(|v| v.as_str())
                .unwrap_or("-");
            ctx.out.section("Repost Resolved");
            ctx.out.kv("Source", src);
            ctx.out.kv("Media", url);
            Ok(())
        }
        RepostsCmd::Cache { clear } => {
            if clear {
                let resp = with_auth(ctx, || ctx.api.clear_repost_cache()).await?;
                if ctx.out.json {
                    ctx.out.print_json(&resp);
                } else {
                    let freed = resp
                        .get("freed_bytes")
                        .and_then(|v| v.as_u64())
                        .unwrap_or(0);
                    ctx.out
                        .ok(&format!("Cleared repost cache (freed {})", format_bytes(freed)));
                }
                return Ok(());
            }
            let st = with_auth(ctx, || ctx.api.repost_cache_stats()).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
                return Ok(());
            }
            ctx.out.section("Smart Repost Cache");
            let ratio = if st.max_bytes > 0 {
                st.total_bytes as f64 / st.max_bytes as f64
            } else {
                0.0
            };
            ctx.out.kv(
                "Usage",
                &format!(
                    "{} {} / {}",
                    render_bar(ratio, 18, ctx.out.caps.unicode),
                    format_bytes(st.total_bytes),
                    format_bytes(st.max_bytes)
                ),
            );
            ctx.out.kv("Cached Items", &st.item_count.to_string());
            ctx.out.kv("Retention", &format!("{} days", st.retention_days));
            Ok(())
        }
    }
}
