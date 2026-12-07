use serde_json::json;

use crate::api::ApiError;
use crate::cli::StorageCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{tr, Key};
use crate::output::progress::byte_bar;
use crate::output::prompt;
use crate::output::table::{render_responsive, Column};
use crate::output::{format_bytes, human_provider_name, render_bar};

pub async fn run(ctx: &AppCtx, action: StorageCmd) -> Result<(), ApiError> {
    match action {
        StorageCmd::Status => {
            let st = with_auth(ctx, || ctx.api.get_storage()).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
                return Ok(());
            }
            ctx.out.section("Storage & Archive Vault");
            let vault_txt = if st.vault_isolated {
                format!(
                    "{}{}",
                    tr(ctx.lang, Key::VaultProtected),
                    if st.vault_nomedia { " · Gallery Hidden" } else { "" }
                )
            } else {
                tr(ctx.lang, Key::VaultStandard).to_string()
            };
            ctx.out.kv("Vault", &vault_txt);
            ctx.out.kv("Total Used", &format_bytes(st.total_bytes));

            let denom = st.total_bytes.max(1) as f64;
            for (lbl, val) in [
                ("Archives", st.archives_bytes),
                ("Database", st.db_bytes),
                ("Repost Cache", st.repost_cache_bytes),
                ("Comment Media", st.comment_cache_bytes),
                ("Logs", st.logs_bytes),
                ("Orphan Folders", st.orphan_bytes),
            ] {
                let ratio = val as f64 / denom;
                ctx.out.kv(
                    lbl,
                    &format!(
                        "{} {:>9} ({:>2}%)",
                        render_bar(ratio, 14, ctx.out.caps.unicode),
                        format_bytes(val),
                        (ratio * 100.0).round() as u64
                    ),
                );
            }

            if !st.targets.is_empty() {
                ctx.out.section("Per-Profile Storage");
                let mut sorted = st.targets;
                sorted.sort_by(|a, b| b.total_bytes.cmp(&a.total_bytes));
                let cols = vec![
                    Column::new("Profile", 16, 1),
                    Column::new("Total", 10, 1).right(),
                    Column::new("Files", 6, 1).right(),
                    Column::new("Posts", 9, 2).right(),
                    Column::new("Reels", 9, 2).right(),
                    Column::new("Stories", 9, 3).right(),
                    Column::new("Comments", 8, 3).right(),
                ];
                let rows = sorted
                    .iter()
                    .map(|t| {
                        vec![
                            format!("@{}", t.username),
                            format_bytes(t.total_bytes),
                            t.file_count.to_string(),
                            format_bytes(t.posts_bytes),
                            format_bytes(t.reels_bytes),
                            format_bytes(t.stories_bytes),
                            t.comments_count.to_string(),
                        ]
                    })
                    .collect::<Vec<_>>();
                print!("{}", render_responsive(&ctx.out, &cols, &rows));
            }
            Ok(())
        }
        StorageCmd::Export { target, out } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let dest = out.unwrap_or_else(|| {
                ctx.cfg
                    .default_export_path(&format!("instalogger_{}.zip", t.username))
            });
            let pb = byte_bar(&ctx.out, None, &format!("Exporting @{}", t.username));
            let bytes = with_auth(ctx, || {
                let pb_ref = pb.clone();
                let dest_ref = dest.clone();
                let tid = t.id.clone();
                async move {
                    ctx.api
                        .export_target_zip(&tid, &dest_ref, |written, total| {
                            if let Some(len) = total {
                                pb_ref.set_length(len);
                            }
                            pb_ref.set_position(written);
                        })
                        .await
                }
            })
            .await;
            pb.finish_and_clear();
            let written = bytes?;
            if ctx.out.json {
                ctx.out
                    .print_json(&json!({ "saved_to": dest, "bytes": written }));
            } else {
                ctx.out.ok(&format!(
                    "Archive exported to {:?} ({})",
                    dest,
                    format_bytes(written)
                ));
            }
            Ok(())
        }
        StorageCmd::Cleanup { scope, target, yes } => {
            let target_id = if let Some(ref u) = target {
                Some(with_auth(ctx, || ctx.api.resolve_target(u)).await?.id)
            } else {
                None
            };
            let label = match target.as_deref() {
                Some(u) => format!("Clean '{}' for @{}?", scope, u.trim_start_matches('@')),
                None => format!("Run storage cleanup '{}'?", scope),
            };
            let confirmed = prompt::confirm(&label, yes, ctx.out.non_interactive)
                .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            if !confirmed {
                return Ok(());
            }
            let resp =
                with_auth(ctx, || ctx.api.cleanup_storage(&scope, target_id.as_deref())).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Storage cleanup '{}' completed.", scope));
            }
            Ok(())
        }
        StorageCmd::Engines { reset } => {
            if reset {
                let resp = with_auth(ctx, || ctx.api.reset_providers()).await?;
                if ctx.out.json {
                    ctx.out.print_json(&resp);
                } else {
                    ctx.out.ok("Download engine cooldowns reset.");
                }
                return Ok(());
            }
            let list = with_auth(ctx, || ctx.api.list_providers()).await?;
            if ctx.out.json {
                ctx.out.print_json(&json!({ "engines": list }));
                return Ok(());
            }
            ctx.out.section("Download Engines");
            let cols = vec![
                Column::new("Engine", 16, 1),
                Column::new("Health", 10, 1),
                Column::new("OK", 6, 1).right(),
                Column::new("Fail", 6, 1).right(),
                Column::new("Last Issue", 28, 2),
            ];
            let rows = list
                .iter()
                .map(|p| {
                    vec![
                        human_provider_name(&p.provider_id).to_string(),
                        p.status.clone(),
                        p.success_count.to_string(),
                        p.failure_count.to_string(),
                        p.last_error.clone().unwrap_or_else(|| "-".to_string()),
                    ]
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
    }
}
