use indicatif::{ProgressBar, ProgressStyle};
use serde_json::json;
use std::time::Duration;

use crate::api::ApiError;
use crate::cli::CommentsCmd;
use crate::commands::{with_auth, AppCtx};
use crate::i18n::{tr, Key};
use crate::output::format_relative_time;
use crate::output::progress::spinner;
use crate::output::table::{render_responsive, Column};

pub async fn run(ctx: &AppCtx, action: CommentsCmd) -> Result<(), ApiError> {
    match action {
        CommentsCmd::Ls {
            target,
            shortcode,
            limit,
            search,
            deleted_only,
        } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let all_comments = if let Some(ref sc) = shortcode {
                with_auth(ctx, || ctx.api.list_post_comments(&t.id, sc)).await?
            } else {
                let fetch_lim = if limit == 0 { None } else { Some(limit.max(500)) };
                with_auth(ctx, || ctx.api.list_target_comments(&t.id, fetch_lim)).await?
            };
            let q = search.as_deref().unwrap_or("").trim().to_ascii_lowercase();
            let filtered: Vec<_> = all_comments
                .into_iter()
                .filter(|c| {
                    if deleted_only && !c.is_deleted {
                        return false;
                    }
                    if !q.is_empty() {
                        let hit = c.author_username.to_ascii_lowercase().contains(&q)
                            || c.author_full_name.to_ascii_lowercase().contains(&q)
                            || c.text.to_ascii_lowercase().contains(&q)
                            || c.post_id.to_ascii_lowercase().contains(&q);
                        if !hit {
                            return false;
                        }
                    }
                    true
                })
                .collect();
            let total = filtered.len();
            let slice: Vec<_> = if limit == 0 {
                filtered
            } else {
                filtered.into_iter().take(limit).collect()
            };
            if ctx.out.json {
                ctx.out.print_json(&json!({
                    "target": t.username,
                    "shortcode": shortcode,
                    "count": total,
                    "comments": slice
                }));
                return Ok(());
            }
            let heading = match shortcode.as_deref() {
                Some(sc) => format!("Comments · /p/{} ({})", sc, total),
                None => format!("Comments · @{} ({})", t.username, total),
            };
            ctx.out.section(&heading);
            if slice.is_empty() {
                ctx.out.warn(tr(ctx.lang, Key::EmptyComments));
                return Ok(());
            }
            let show_post_col = shortcode.is_none();
            let mut cols = vec![Column::new("Author", 18, 1)];
            if show_post_col {
                cols.push(Column::new("Post", 12, 2));
            }
            cols.push(Column::new("Comment", 34, 1));
            cols.push(Column::new("Likes", 6, 2).right());
            cols.push(Column::new("When", 7, 2).right());
            let rows = slice
                .iter()
                .map(|c| {
                    let prefix = if c.parent_comment_id.is_some() {
                        if ctx.out.caps.unicode { "↳ " } else { "-> " }
                    } else {
                        ""
                    };
                    let del = if c.is_deleted { "[DELETED] " } else { "" };
                    let gif = if c.media_url.as_deref().is_some_and(|u| !u.is_empty())
                        || c.media_type.as_deref().is_some_and(|m| !m.is_empty())
                    {
                        " [Media/GIF]"
                    } else {
                        ""
                    };
                    let mut row = vec![format!("{}@{}", prefix, c.author_username)];
                    if show_post_col {
                        row.push(c.post_id.clone());
                    }
                    row.push(format!("{}{}{}", del, c.text.replace('\n', " "), gif));
                    row.push(c.like_count.to_string());
                    row.push(format_relative_time(Some(&c.created_at)));
                    row
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
        CommentsCmd::Sync {
            target,
            shortcode,
            limit,
        } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let sp = spinner(&ctx.out, &format!("Syncing comments for /p/{}...", shortcode));
            let resp =
                with_auth(ctx, || ctx.api.sync_post_comments(&t.id, &shortcode, limit)).await;
            sp.finish_and_clear();
            let resp = resp?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                let count = resp.get("count").and_then(|v| v.as_u64()).unwrap_or(0);
                let deleted = resp
                    .get("deleted_count")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(0);
                ctx.out.ok(&format!(
                    "Synced {} comments for /p/{} ({} marked deleted)",
                    count, shortcode, deleted
                ));
            }
            Ok(())
        }
        CommentsCmd::Export {
            target,
            shortcode,
            format,
            out,
        } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let body =
                with_auth(ctx, || ctx.api.export_post_comments(&t.id, &shortcode, &format))
                    .await?;
            if let Some(path) = out {
                std::fs::write(&path, &body)
                    .map_err(|e| ApiError::Server(format!("Write {:?}: {}", path, e)))?;
                if ctx.out.json {
                    ctx.out.print_json(&json!({ "saved_to": path, "bytes": body.len() }));
                } else {
                    ctx.out.ok(&format!("Exported comments to {:?}", path));
                }
            } else {
                print!("{}", body);
            }
            Ok(())
        }
        CommentsCmd::ArchiveAll {
            target,
            max_posts,
            limit_per_post,
            watch,
        } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let job = with_auth(ctx, || {
                ctx.api
                    .archive_all_comments(&t.id, limit_per_post, max_posts)
            })
            .await?;
            if ctx.out.json && !watch {
                ctx.out.print_json(&job);
                return Ok(());
            }
            if !watch {
                ctx.out.ok(&format!(
                    "Batch comment archive started for @{} ({} posts)",
                    t.username, job.total_posts
                ));
                return Ok(());
            }

            let pb = if !ctx.out.json && ctx.out.caps.is_tty {
                let b = ProgressBar::new(job.total_posts.max(1) as u64);
                b.set_style(
                    ProgressStyle::with_template(
                        "{spinner:.cyan} [{bar:24.cyan/dim}] {pos}/{len} posts · {msg}",
                    )
                    .unwrap_or_else(|_| ProgressStyle::default_bar())
                    .progress_chars(if ctx.out.caps.unicode { "█▓░" } else { "#>-" }),
                );
                b
            } else {
                ProgressBar::hidden()
            };

            loop {
                let st = with_auth(ctx, || ctx.api.comment_archive_status(&t.id)).await?;
                pb.set_length(st.total_posts.max(1) as u64);
                pb.set_position(st.processed_posts as u64);
                pb.set_message(format!(
                    "{} comments · {}",
                    st.total_comments_collected,
                    st.current_shortcode.as_deref().unwrap_or("done")
                ));
                if !st.running {
                    if ctx.out.json {
                        ctx.out.print_json(&st);
                    } else {
                        pb.finish_with_message(format!(
                            "Finished: {} comments across {}/{} posts (failed: {})",
                            st.total_comments_collected,
                            st.succeeded_posts,
                            st.total_posts,
                            st.failed_posts
                        ));
                    }
                    break;
                }
                tokio::select! {
                    _ = tokio::time::sleep(Duration::from_millis(800)) => {}
                    _ = tokio::signal::ctrl_c() => {
                        pb.abandon_with_message("Detached (job continues in background)");
                        break;
                    }
                }
            }
            Ok(())
        }
        CommentsCmd::ArchiveStatus { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let st = with_auth(ctx, || ctx.api.comment_archive_status(&t.id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&st);
                return Ok(());
            }
            ctx.out
                .section(&format!("Batch Comment Archive · @{}", t.username));
            ctx.out.kv("Running", if st.running { "Yes" } else { "No" });
            ctx.out.kv(
                "Progress",
                &format!("{}/{} posts", st.processed_posts, st.total_posts),
            );
            ctx.out.kv("Comments Saved", &st.total_comments_collected.to_string());
            if let Some(sc) = st.current_shortcode {
                ctx.out.kv("Current Post", &sc);
            }
            if let Some(err) = st.last_error {
                ctx.out.kv("Last Error", &err);
            }
            Ok(())
        }
        CommentsCmd::ArchiveCancel { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let resp = with_auth(ctx, || ctx.api.cancel_comment_archive(&t.id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Cancel requested for @{}", t.username));
            }
            Ok(())
        }
    }
}
