use serde_json::json;

use crate::api::ApiError;
use crate::cli::FollowersCmd;
use crate::commands::{with_auth, AppCtx};
use crate::output::format_relative_time;
use crate::output::progress::spinner;
use crate::output::table::{render_responsive, Column};

pub async fn run(ctx: &AppCtx, action: FollowersCmd) -> Result<(), ApiError> {
    match action {
        FollowersCmd::Ls {
            target,
            kind,
            search,
            limit,
        } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let rel = with_auth(ctx, || ctx.api.get_relationships(&t.id)).await?;
            let q = search.as_deref().map(|s| s.to_ascii_lowercase());

            if ctx.out.json {
                ctx.out.print_json(&rel);
                return Ok(());
            }

            let kind_l = kind.to_ascii_lowercase();
            if kind_l == "audits" {
                let items: Vec<_> = rel
                    .audits
                    .into_iter()
                    .filter(|a| {
                        q.as_deref()
                            .map(|s| {
                                a.username.to_ascii_lowercase().contains(s)
                                    || a.full_name.to_ascii_lowercase().contains(s)
                            })
                            .unwrap_or(true)
                    })
                    .take(limit)
                    .collect();
                ctx.out
                    .section(&format!("Follower Audits · @{} ({})", t.username, items.len()));
                if items.is_empty() {
                    ctx.out.warn("No follower/following changes recorded yet.");
                    return Ok(());
                }
                let cols = vec![
                    Column::new("Change", 14, 1),
                    Column::new("Account", 18, 1),
                    Column::new("Name", 20, 2),
                    Column::new("When", 6, 1).right(),
                ];
                let rows = items
                    .iter()
                    .map(|a| {
                        let ev = match a.event_type.as_str() {
                            "follower_gained" => "+ Follower",
                            "follower_lost" => "- Follower",
                            "following_gained" => "+ Following",
                            "following_lost" => "- Following",
                            other => other,
                        };
                        vec![
                            ev.to_string(),
                            format!("@{}", a.username),
                            a.full_name.clone(),
                            format_relative_time(Some(&a.timestamp)),
                        ]
                    })
                    .collect::<Vec<_>>();
                print!("{}", render_responsive(&ctx.out, &cols, &rows));
                return Ok(());
            }

            let (title, list) = if kind_l == "following" {
                ("Following", rel.following)
            } else {
                ("Followers", rel.followers)
            };
            let total = list.len();
            let filtered: Vec<_> = list
                .into_iter()
                .filter(|u| {
                    q.as_deref()
                        .map(|s| {
                            u.username.to_ascii_lowercase().contains(s)
                                || u.full_name.to_ascii_lowercase().contains(s)
                        })
                        .unwrap_or(true)
                })
                .take(limit)
                .collect();
            ctx.out.section(&format!(
                "{} · @{} (showing {} of {})",
                title,
                t.username,
                filtered.len(),
                total
            ));
            if filtered.is_empty() {
                ctx.out.warn("No accounts found. Run `instalogger followers sync <user>` first.");
                return Ok(());
            }
            let cols = vec![
                Column::new("Account", 20, 1),
                Column::new("Full Name", 24, 1),
                Column::new("Privacy", 8, 2),
            ];
            let rows = filtered
                .iter()
                .map(|u| {
                    vec![
                        format!("@{}", u.username),
                        u.full_name.clone(),
                        if u.is_private { "Private" } else { "Public" }.to_string(),
                    ]
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
        FollowersCmd::Sync { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let sp = spinner(&ctx.out, &format!("Syncing followers for @{}...", t.username));
            let resp = with_auth(ctx, || ctx.api.sync_relationships(&t.id)).await;
            sp.finish_and_clear();
            let resp = resp?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                let fl = resp
                    .get("followers")
                    .and_then(|v| v.as_array())
                    .map(|a| a.len())
                    .unwrap_or(0);
                let fg = resp
                    .get("following")
                    .and_then(|v| v.as_array())
                    .map(|a| a.len())
                    .unwrap_or(0);
                ctx.out.ok(&format!(
                    "Synced @{}: {} followers, {} following",
                    t.username, fl, fg
                ));
            }
            let _ = json!(null);
            Ok(())
        }
    }
}
