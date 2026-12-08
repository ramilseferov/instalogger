use serde_json::json;

use crate::api::ApiError;
use crate::cli::TargetsCmd;
use crate::commands::{downloads, with_auth, AppCtx};
use crate::i18n::{tr, Key};
use crate::output::progress::spinner;
use crate::output::prompt;
use crate::output::table::{render_responsive, Column};
use crate::output::{
    format_bytes, format_count, format_relative_time, render_braille_chart,
};
use crate::theme::ColorTier;
use crate::tui::media_viewer;

pub async fn run(ctx: &AppCtx, action: TargetsCmd) -> Result<(), ApiError> {
    match action {
        TargetsCmd::Ls {
            status,
            turbo,
            search,
        } => {
            let mut list = with_auth(ctx, || ctx.api.list_targets()).await?;
            if let Some(ref st) = status {
                list.retain(|t| t.status.eq_ignore_ascii_case(st));
            }
            if turbo {
                list.retain(|t| t.turbo_mode);
            }
            if let Some(ref q) = search {
                let ql = q.to_ascii_lowercase();
                list.retain(|t| {
                    t.username.to_ascii_lowercase().contains(&ql)
                        || t.full_name.to_ascii_lowercase().contains(&ql)
                });
            }
            if ctx.out.json {
                ctx.out.print_json(&json!({ "targets": list }));
                return Ok(());
            }
            if list.is_empty() {
                ctx.out.warn(tr(ctx.lang, Key::EmptyProfiles));
                return Ok(());
            }
            let cols = vec![
                Column::new("Profile", 14, 1),
                Column::new("Status", 8, 1),
                Column::new("Followers", 9, 1).right(),
                Column::new("Posts", 6, 2).right(),
                Column::new("Privacy", 8, 2),
                Column::new("Mode", 8, 3),
                Column::new("Checked", 7, 2).right(),
            ];
            let rows: Vec<Vec<String>> = list
                .iter()
                .map(|t| {
                    let st = if t.status == "paused" {
                        tr(ctx.lang, Key::Paused)
                    } else if t.status == "error" {
                        tr(ctx.lang, Key::Failed)
                    } else {
                        tr(ctx.lang, Key::Active)
                    };
                    let mode = if t.turbo_mode {
                        format!("Turbo ({}s)", t.check_interval_seconds)
                    } else {
                        format!("{}s", t.check_interval_seconds)
                    };
                    vec![
                        format!("@{}", t.username),
                        st.to_string(),
                        format_count(t.followers_count),
                        format_count(t.media_count),
                        if t.is_private {
                            tr(ctx.lang, Key::Private).to_string()
                        } else {
                            tr(ctx.lang, Key::Public).to_string()
                        },
                        mode,
                        format_relative_time(t.last_checked_at.as_deref()),
                    ]
                })
                .collect();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
        TargetsCmd::Add { username, turbo } => {
            let sp = spinner(&ctx.out, &format!("Adding @{}...", username.trim_start_matches('@')));
            let resp = with_auth(ctx, || ctx.api.add_target(&username, turbo)).await;
            sp.finish_and_clear();
            let resp = resp?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
                return Ok(());
            }
            let u = resp
                .pointer("/target/username")
                .and_then(|v| v.as_str())
                .unwrap_or(&username);
            ctx.out.ok(&format!("Now monitoring @{}", u));
            if let Some(w) = resp.get("warning").and_then(|v| v.as_str()) {
                if !w.is_empty() {
                    ctx.out.warn(w);
                }
            }
            Ok(())
        }
        TargetsCmd::Show { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let pool = with_auth(ctx, || ctx.api.get_target_pool(&t.id))
                .await
                .unwrap_or_default();
            let logs = with_auth(ctx, || ctx.api.get_target_logs(&t.id))
                .await
                .unwrap_or_default();
            if ctx.out.json {
                ctx.out
                    .print_json(&json!({ "target": t, "pool": pool, "recent_logs": &logs[..logs.len().min(10)] }));
                return Ok(());
            }
            ctx.out.section(&format!("@{}", t.username));
            if !t.full_name.is_empty() {
                ctx.out.kv("Name", &t.full_name);
            }
            if !t.biography.is_empty() {
                ctx.out.kv("Bio", &t.biography.replace('\n', " / "));
            }
            ctx.out.kv("Status", &t.status);
            ctx.out.kv(
                "Privacy",
                if t.is_private {
                    tr(ctx.lang, Key::Private)
                } else {
                    tr(ctx.lang, Key::Public)
                },
            );
            ctx.out.kv(
                "Counts",
                &format!(
                    "{} followers · {} following · {} posts",
                    format_count(t.followers_count),
                    format_count(t.following_count),
                    format_count(t.media_count)
                ),
            );
            ctx.out.kv(
                "Check Interval",
                &format!(
                    "{}s {}",
                    t.check_interval_seconds,
                    if t.turbo_mode { "(Turbo)" } else { "" }
                ),
            );
            ctx.out.kv(
                "Policies",
                &format!(
                    "Session: {} · Cloud API: {} · Pool: {}",
                    t.session_policy, t.api_gateway_policy, pool.override_mode
                ),
            );
            ctx.out.kv(
                "Last Checked",
                &format_relative_time(t.last_checked_at.as_deref()),
            );
            if !logs.is_empty() {
                ctx.out.section("Recent Changes");
                for l in logs.iter().take(6) {
                    println!(
                        "  {}  {}  {} -> {}",
                        format_relative_time(Some(&l.timestamp)),
                        l.event_type,
                        l.old_value,
                        l.new_value
                    );
                }
            }
            Ok(())
        }
        TargetsCmd::Rm { target, yes } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let confirmed = prompt::confirm(
                &format!("Stop monitoring and remove @{}?", t.username),
                yes,
                ctx.out.non_interactive,
            )
            .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            if !confirmed {
                return Ok(());
            }
            let resp = with_auth(ctx, || ctx.api.delete_target(&t.id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Removed @{}", t.username));
            }
            Ok(())
        }
        TargetsCmd::Check { target, all } => {
            if all || target.as_deref() == Some("all") {
                let list = with_auth(ctx, || ctx.api.list_targets()).await?;
                let mut results = Vec::new();
                for t in list.into_iter().filter(|x| x.status != "paused") {
                    let sp = spinner(&ctx.out, &format!("Checking @{}...", t.username));
                    let res = with_auth(ctx, || ctx.api.check_target_now(&t.id)).await;
                    sp.finish_and_clear();
                    match res {
                        Ok(v) => {
                            if !ctx.out.json {
                                ctx.out.ok(&format!("Checked @{}", t.username));
                            }
                            results.push(v);
                        }
                        Err(e) => {
                            if !ctx.out.json {
                                ctx.out.warn(&format!("@{}: {}", t.username, e));
                            }
                        }
                    }
                }
                if ctx.out.json {
                    ctx.out.print_json(&json!({ "checked": results }));
                }
                return Ok(());
            }
            let name = target.ok_or_else(|| {
                ApiError::BadRequest("Specify a profile username or pass --all".into())
            })?;
            let t = with_auth(ctx, || ctx.api.resolve_target(&name)).await?;
            let sp = spinner(&ctx.out, &format!("Checking @{}...", t.username));
            let resp = with_auth(ctx, || ctx.api.check_target_now(&t.id)).await;
            sp.finish_and_clear();
            let resp = resp?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Checked @{}", t.username));
            }
            Ok(())
        }
        TargetsCmd::Sync { target, watch } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let resp = with_auth(ctx, || ctx.api.sync_target_media(&t.id)).await?;
            if ctx.out.json && !watch {
                ctx.out.print_json(&resp);
                return Ok(());
            }
            if !ctx.out.json {
                ctx.out.ok(&format!("Media archive sync started for @{}", t.username));
            }
            if watch {
                downloads::watch_live(ctx, true).await?;
            }
            Ok(())
        }
        TargetsCmd::Pause { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let resp = with_auth(ctx, || ctx.api.set_target_status(&t.id, "paused")).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Paused @{}", t.username));
            }
            Ok(())
        }
        TargetsCmd::Resume { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let resp = with_auth(ctx, || ctx.api.set_target_status(&t.id, "active")).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Resumed @{}", t.username));
            }
            Ok(())
        }
        TargetsCmd::Turbo { target, state } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let resp = with_auth(ctx, || ctx.api.set_target_turbo(&t.id, state.as_bool())).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!(
                    "Turbo {} for @{}",
                    if state.as_bool() { "enabled" } else { "disabled" },
                    t.username
                ));
            }
            Ok(())
        }
        TargetsCmd::Interval { target, seconds } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let resp = with_auth(ctx, || ctx.api.set_target_interval(&t.id, seconds)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                let actual = resp
                    .get("check_interval_seconds")
                    .and_then(|v| v.as_i64())
                    .unwrap_or(seconds);
                ctx.out
                    .ok(&format!("Check interval for @{} set to {}s", t.username, actual));
            }
            Ok(())
        }
        TargetsCmd::Policy {
            target,
            session,
            api,
        } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            if session.is_none() && api.is_none() {
                if ctx.out.json {
                    ctx.out.print_json(&json!({
                        "username": t.username,
                        "session_policy": t.session_policy,
                        "api_gateway_policy": t.api_gateway_policy
                    }));
                } else {
                    ctx.out.section(&format!("Policies · @{}", t.username));
                    ctx.out.kv("Session Policy", &t.session_policy);
                    ctx.out.kv("Cloud API Policy", &t.api_gateway_policy);
                }
                return Ok(());
            }
            let resp = with_auth(ctx, || {
                ctx.api
                    .set_target_policies(&t.id, session.as_deref(), api.as_deref())
            })
            .await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Updated policies for @{}", t.username));
            }
            Ok(())
        }
        TargetsCmd::Pool {
            target,
            mode,
            threshold,
            percent,
            digest,
            cooldown,
        } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            if mode.is_none()
                && threshold.is_none()
                && percent.is_none()
                && digest.is_none()
                && cooldown.is_none()
            {
                let pool = with_auth(ctx, || ctx.api.get_target_pool(&t.id)).await?;
                if ctx.out.json {
                    ctx.out.print_json(&pool);
                } else {
                    ctx.out.section(&format!("Follower Pool · @{}", t.username));
                    ctx.out.kv("Mode", &pool.override_mode);
                    ctx.out.kv("Fixed Threshold", &pool.custom_threshold.to_string());
                    ctx.out.kv("Percent Threshold", &format!("{}%", pool.custom_percent));
                    ctx.out.kv("Digest Window", &format!("{} min", pool.custom_digest_minutes));
                    ctx.out.kv("Cooldown", &format!("{} min", pool.custom_cooldown_minutes));
                }
                return Ok(());
            }
            let cur = with_auth(ctx, || ctx.api.get_target_pool(&t.id)).await?;
            let payload = json!({
                "override_mode": mode.unwrap_or(cur.override_mode),
                "custom_threshold": threshold.unwrap_or(cur.custom_threshold),
                "custom_percent": percent.unwrap_or(cur.custom_percent),
                "custom_digest_minutes": digest.unwrap_or(cur.custom_digest_minutes),
                "custom_cooldown_minutes": cooldown.unwrap_or(cur.custom_cooldown_minutes),
            });
            let resp = with_auth(ctx, || ctx.api.update_target_pool(&t.id, payload.clone())).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Updated follower pool for @{}", t.username));
            }
            Ok(())
        }
        TargetsCmd::PoolFlush { target } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let resp = with_auth(ctx, || ctx.api.flush_target_pool(&t.id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&resp);
            } else {
                ctx.out.ok(&format!("Flushed follower pool for @{}", t.username));
            }
            Ok(())
        }
        TargetsCmd::History { target, range } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let pts = with_auth(ctx, || ctx.api.get_target_history(&t.id, &range)).await?;
            if ctx.out.json {
                ctx.out.print_json(&json!({ "target": t.username, "range": range, "history": pts }));
                return Ok(());
            }
            ctx.out
                .section(&format!("Follower Growth · @{} ({})", t.username, range));
            if pts.is_empty() {
                ctx.out.warn("No growth history recorded in this range.");
                return Ok(());
            }
            let followers: Vec<i64> = pts.iter().map(|p| p.followers_count).collect();
            let following: Vec<i64> = pts.iter().map(|p| p.following_count).collect();
            let timestamps: Vec<String> = pts.iter().map(|p| p.recorded_at.clone()).collect();
            let chart_w = (ctx.out.width as usize).saturating_sub(14).clamp(24, 68);
            let chart = render_braille_chart(
                &followers,
                &following,
                &timestamps,
                chart_w,
                9,
                ctx.out.caps.unicode,
            );
            print!("{}", chart);

            let f_first = followers.first().copied().unwrap_or(0);
            let f_last = followers.last().copied().unwrap_or(0);
            let f_delta = f_last - f_first;
            let f_sign = if f_delta >= 0 { "+" } else { "" };

            let g_first = following.first().copied().unwrap_or(0);
            let g_last = following.last().copied().unwrap_or(0);
            let g_delta = g_last - g_first;
            let g_sign = if g_delta >= 0 { "+" } else { "" };

            ctx.out.kv(
                "Followers",
                &format!(
                    "{} -> {} ({}{}, {} samples)",
                    format_count(f_first),
                    format_count(f_last),
                    f_sign,
                    f_delta,
                    pts.len()
                ),
            );
            if following.iter().any(|&v| v > 0) {
                ctx.out.kv(
                    "Following",
                    &format!(
                        "{} -> {} ({}{})",
                        format_count(g_first),
                        format_count(g_last),
                        g_sign,
                        g_delta
                    ),
                );
            }
            Ok(())
        }
        TargetsCmd::Logs { target, limit } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let logs = with_auth(ctx, || ctx.api.get_target_logs(&t.id)).await?;
            let slice: Vec<_> = logs.into_iter().take(limit).collect();
            if ctx.out.json {
                ctx.out.print_json(&json!({ "logs": slice }));
                return Ok(());
            }
            if slice.is_empty() {
                ctx.out.warn("No timeline changes recorded yet.");
                return Ok(());
            }
            let cols = vec![
                Column::new("When", 7, 1),
                Column::new("Event", 16, 1),
                Column::new("Before", 18, 2),
                Column::new("After", 18, 1),
            ];
            let rows = slice
                .iter()
                .map(|l| {
                    vec![
                        format_relative_time(Some(&l.timestamp)),
                        l.event_type.clone(),
                        l.old_value.clone(),
                        l.new_value.clone(),
                    ]
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
        TargetsCmd::Avatars { target, rm } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            if let Some(filename) = rm {
                let resp = with_auth(ctx, || ctx.api.delete_target_avatar(&t.id, &filename)).await?;
                if ctx.out.json {
                    ctx.out.print_json(&resp);
                } else {
                    ctx.out.ok(&format!("Deleted avatar {}", filename));
                }
                return Ok(());
            }
            let avatars = with_auth(ctx, || ctx.api.get_target_avatars(&t.id)).await?;
            if ctx.out.json {
                ctx.out.print_json(&json!({ "avatars": avatars }));
                return Ok(());
            }
            ctx.out.section(&format!("Avatars · @{}", t.username));
            for av in avatars {
                let name = av.rsplit('/').next().unwrap_or(&av);
                println!("  {}", name);
            }
            Ok(())
        }
        TargetsCmd::Media {
            target,
            media_type,
            assets,
            rm,
        } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            if let Some(mid) = rm {
                let resp = with_auth(ctx, || ctx.api.delete_media_item(&t.id, &mid)).await?;
                if ctx.out.json {
                    ctx.out.print_json(&resp);
                } else {
                    let freed = resp
                        .get("freed_bytes")
                        .and_then(|v| v.as_u64())
                        .unwrap_or(0);
                    ctx.out.ok(&format!(
                        "Deleted media {} (freed {})",
                        mid,
                        format_bytes(freed)
                    ));
                }
                return Ok(());
            }
            if let Some(mid) = assets {
                let list = with_auth(ctx, || ctx.api.list_media_assets(&t.id, &mid)).await?;
                if ctx.out.json {
                    ctx.out.print_json(&json!({ "assets": list }));
                    return Ok(());
                }
                let cols = vec![
                    Column::new("#", 3, 1),
                    Column::new("Type", 8, 1),
                    Column::new("Size", 10, 1).right(),
                    Column::new("File", 28, 2),
                ];
                let rows = list
                    .iter()
                    .map(|a| {
                        vec![
                            a.position.to_string(),
                            a.media_type.clone(),
                            format_bytes(a.file_size_bytes.max(0) as u64),
                            a.relative_file_path.clone(),
                        ]
                    })
                    .collect::<Vec<_>>();
                print!("{}", render_responsive(&ctx.out, &cols, &rows));
                return Ok(());
            }
            let items =
                with_auth(ctx, || ctx.api.list_target_media(&t.id, media_type.as_deref())).await?;
            if ctx.out.json {
                ctx.out.print_json(&json!({ "items": items }));
                return Ok(());
            }
            if items.is_empty() {
                ctx.out.warn(tr(ctx.lang, Key::EmptyMedia));
                return Ok(());
            }
            let cols = vec![
                Column::new("ID", 16, 1),
                Column::new("Type", 9, 1),
                Column::new("Status", 10, 1),
                Column::new("Size", 9, 2).right(),
                Column::new("Posted", 8, 2).right(),
                Column::new("Caption", 24, 3),
            ];
            let rows = items
                .iter()
                .map(|m| {
                    let st = if m.is_vanished {
                        format!("{} (Vanished)", m.download_status)
                    } else {
                        m.download_status.clone()
                    };
                    vec![
                        m.id.clone(),
                        m.media_type.clone(),
                        st,
                        format_bytes(m.file_size_bytes.max(0) as u64),
                        format_relative_time(Some(&m.posted_at)),
                        m.caption
                            .clone()
                            .unwrap_or_default()
                            .replace('\n', " "),
                    ]
                })
                .collect::<Vec<_>>();
            print!("{}", render_responsive(&ctx.out, &cols, &rows));
            Ok(())
        }
        TargetsCmd::Open {
            target,
            media_id,
            no_native,
        } => {
            let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
            let items = with_auth(ctx, || ctx.api.list_target_media(&t.id, None)).await?;
            let q = media_id.trim();

            let matched = items
                .iter()
                .find(|m| m.id == q)
                .or_else(|| items.iter().find(|m| m.id.starts_with(q) || m.relative_file_path.ends_with(q)));

            let (rel_path, media_type, size_bytes, caption, posted_at, vanished, label) =
                if let Some(m) = matched {
                    (
                        m.relative_file_path.clone(),
                        m.media_type.clone(),
                        m.file_size_bytes.max(0) as u64,
                        m.caption.clone().unwrap_or_default(),
                        m.posted_at.clone(),
                        m.is_vanished,
                        m.id.clone(),
                    )
                } else {
                    let avatars = with_auth(ctx, || ctx.api.get_target_avatars(&t.id)).await?;
                    let av = avatars
                        .into_iter()
                        .find(|a| a == q || a.ends_with(q) || a.rsplit('/').next() == Some(q))
                        .ok_or_else(|| {
                            ApiError::NotFound(format!("Media or avatar '{}' not found for @{}", q, t.username))
                        })?;
                    let fname = av.rsplit('/').next().unwrap_or(&av).to_string();
                    (av, "avatar".to_string(), 0, String::new(), String::new(), false, fname)
                };

            let local_file = media_viewer::find_local_archive_file(&rel_path);
            let bytes = if let Some(ref lp) = local_file {
                std::fs::read(lp).ok()
            } else if !rel_path.is_empty() {
                with_auth(ctx, || ctx.api.download_archive_bytes(&rel_path))
                    .await
                    .ok()
            } else {
                None
            };

            let fname_hint = rel_path
                .rsplit('/')
                .next()
                .filter(|s| !s.is_empty())
                .unwrap_or(&label);

            if ctx.out.json {
                ctx.out.print_json(&json!({
                    "target": t.username,
                    "media_id": label,
                    "media_type": media_type,
                    "relative_file_path": rel_path,
                    "local_path": local_file.as_ref().map(|p| p.display().to_string()),
                    "bytes": bytes.as_ref().map(|b| b.len()).unwrap_or(0),
                    "is_vanished": vanished
                }));
                if !no_native {
                    let _ = media_viewer::open_in_native_viewer(
                        local_file.as_deref(),
                        bytes.as_deref(),
                        fname_hint,
                    );
                }
                return Ok(());
            }

            ctx.out.section(&format!("Media · @{} · {}", t.username, label));
            let is_vid = media_viewer::is_video_hint(&media_type, &rel_path);
            if !is_vid {
                if let Some(ref raw) = bytes {
                    let max_w = ctx.out.width.saturating_sub(6).clamp(16, 68);
                    let truecolor = matches!(ctx.out.caps.color, ColorTier::Truecolor);
                    if let Ok((art, (pw, ph))) =
                        media_viewer::render_image_ansi(raw, max_w, 20, ctx.out.caps.unicode, truecolor)
                    {
                        print!("{}", art);
                        ctx.out.kv("Resolution", &format!("{}x{}", pw, ph));
                    }
                }
            }
            ctx.out.kv("Type", &media_type);
            ctx.out.kv("Size", &format_bytes(bytes.as_ref().map(|b| b.len() as u64).unwrap_or(size_bytes)));
            if vanished {
                ctx.out.kv("Status", "VANISHED (preserved in archive)");
            }
            if !posted_at.is_empty() {
                ctx.out.kv("Posted", &posted_at);
            }
            if !caption.trim().is_empty() {
                ctx.out.kv("Caption", &caption.replace('\n', " "));
            }
            if !no_native {
                match media_viewer::open_in_native_viewer(
                    local_file.as_deref(),
                    bytes.as_deref(),
                    fname_hint,
                ) {
                    Ok(msg) => ctx.out.ok(&msg),
                    Err(err) => ctx.out.warn(&err),
                }
            }
            Ok(())
        }
    }
}
