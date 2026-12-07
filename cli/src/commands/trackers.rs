use serde_json::json;

use crate::api::ApiError;
use crate::cli::TrackersCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{tr, Key};
use crate::output::table::{render_responsive, Column};

pub async fn run(ctx: &AppCtx, action: TrackersCmd) -> Result<(), ApiError> {
    match action {
        TrackersCmd::Ls => {
            let list = with_auth(ctx, || ctx.api.list_comment_trackers()).await?;
            let targets = with_auth(ctx, || ctx.api.list_targets())
                .await
                .unwrap_or_default();
            if ctx.out.json {
                ctx.out.print_json(&json!({ "trackers": list }));
                return Ok(());
            }
            ctx.out.section("Comment Trackers");
            if list.is_empty() {
                ctx.out.warn(tr(ctx.lang, Key::EmptyTrackers));
                return Ok(());
            }
            let cols = vec![
                Column::new("ID", 4, 1).right(),
                Column::new("Commenter", 18, 1),
                Column::new("Scope", 14, 1),
                Column::new("State", 8, 1),
                Column::new("Note", 24, 2),
            ];
            let rows = list
                .iter()
                .map(|tr_item| {
                    let scope = match tr_item.target_id.as_deref() {
                        Some(tid) if !tid.is_empty() => targets
                            .iter()
                            .find(|t| t.id == tid)
                            .map(|t| format!("@{}", t.username))
                            .unwrap_or_else(|| tid.to_string()),
                        _ => "All Profiles".to_string(),
                    };
                    vec![
                        tr_item.id.to_string(),
                        format!("@{}", tr_item.tracked_username),
                        scope,
                        if tr_item.enabled { "Active" } else { "Paused" }.to_string(),
                        tr_item.note.clone(),
                    ]
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
        TrackersCmd::Add {
            username,
            target,
            note,
        } => {
            let target_id = if let Some(ref tname) = target {
                Some(with_auth(ctx, || ctx.api.resolve_target(tname)).await?.id)
            } else {
                None
            };
            let resp = with_auth(ctx, || {
                ctx.api
                    .add_comment_tracker(&username, target_id.as_deref(), note.as_deref())
            })
            .await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!(
                    "Now tracking comments from @{}",
                    username.trim_start_matches('@')
                ));
            }
            Ok(())
        }
        TrackersCmd::Toggle { id, state } => {
            let resp =
                with_auth(ctx, || ctx.api.toggle_comment_tracker(id, state.as_bool())).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!(
                    "Tracker #{} {}",
                    id,
                    if state.as_bool() { "enabled" } else { "paused" }
                ));
            }
            Ok(())
        }
        TrackersCmd::Rm { id } => {
            let resp = with_auth(ctx, || ctx.api.delete_comment_tracker(id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Removed tracker #{}", id));
            }
            Ok(())
        }
    }
}
