mod media;

use serde_json::json;

use crate::api::ApiError;
use crate::cli::TargetsCmd;
use crate::commands::{downloads, with_auth, AppCtx};
use crate::i18n::{tr, Key};
use crate::output::progress::spinner;
use crate::output::prompt;
use crate::output::table::{render_responsive, Column};
use crate::output::{format_count, format_relative_time, render_braille_chart};

pub async fn run(ctx: &AppCtx, action: TargetsCmd) -> Result<(), ApiError> {
    match action {
        TargetsCmd::Ls { status, turbo, search } => cmd_list(ctx, status, turbo, search).await,
        TargetsCmd::Add { username, turbo } => cmd_add(ctx, username, turbo).await,
        TargetsCmd::Show { target } => cmd_show(ctx, target).await,
        TargetsCmd::Card { target, refresh } => cmd_card(ctx, target, refresh).await,
        TargetsCmd::Rm { target, yes } => cmd_remove(ctx, target, yes).await,
        TargetsCmd::Check { target, all } => cmd_check(ctx, target, all).await,
        TargetsCmd::Sync { target, watch } => cmd_sync(ctx, target, watch).await,
        TargetsCmd::Pause { target } => cmd_set_status(ctx, target, "paused", "Paused").await,
        TargetsCmd::Resume { target } => cmd_set_status(ctx, target, "active", "Resumed").await,
        TargetsCmd::Turbo { target, state } => cmd_turbo(ctx, target, state.as_bool()).await,
        TargetsCmd::Interval { target, seconds } => cmd_interval(ctx, target, seconds).await,
        TargetsCmd::Policy { target, session, api } => cmd_policy(ctx, target, session, api).await,
        TargetsCmd::Pool {
            target,
            mode,
            threshold,
            percent,
            digest,
            cooldown,
        } => cmd_pool(ctx, target, mode, threshold, percent, digest, cooldown).await,
        TargetsCmd::PoolFlush { target } => cmd_pool_flush(ctx, target).await,
        TargetsCmd::History { target, range } => cmd_history(ctx, target, range).await,
        TargetsCmd::Activity {
            target,
            range,
            category,
            calendar,
            tz_offset,
        } => cmd_activity(ctx, target, range, category, calendar, tz_offset).await,
        TargetsCmd::Logs { target, limit } => cmd_logs(ctx, target, limit).await,
        TargetsCmd::Avatars { target, rm } => media::cmd_avatars(ctx, target, rm).await,
        TargetsCmd::Media {
            target,
            media_type,
            assets,
            rm,
        } => media::cmd_media(ctx, target, media_type, assets, rm).await,
        TargetsCmd::Open {
            target,
            media_id,
            no_native,
        } => media::cmd_open(ctx, target, media_id, no_native).await,
    }
}

async fn cmd_list(
    ctx: &AppCtx,
    status: Option<String>,
    turbo: bool,
    search: Option<String>,
) -> Result<(), ApiError> {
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
            let st = match t.status.as_str() {
                "paused" => tr(ctx.lang, Key::Paused),
                "error" => tr(ctx.lang, Key::Failed),
                _ => tr(ctx.lang, Key::Active),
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

async fn cmd_add(ctx: &AppCtx, username: String, turbo: bool) -> Result<(), ApiError> {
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

async fn cmd_show(ctx: &AppCtx, target: String) -> Result<(), ApiError> {
    let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
    let pool = with_auth(ctx, || ctx.api.get_target_pool(&t.id))
        .await
        .unwrap_or_default();
    let logs = with_auth(ctx, || ctx.api.get_target_logs(&t.id))
        .await
        .unwrap_or_default();
    if ctx.out.json {
        ctx.out.print_json(&json!({
            "target": t,
            "pool": pool,
            "recent_logs": &logs[..logs.len().min(10)]
        }));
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
    ctx.out.kv("Last Checked", &format_relative_time(t.last_checked_at.as_deref()));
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

async fn cmd_card(ctx: &AppCtx, target: String, refresh: bool) -> Result<(), ApiError> {
    let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
    let sp = spinner(&ctx.out, &format!("Loading account card for @{}...", t.username));
    let about = with_auth(ctx, || ctx.api.get_target_about(&t.id, refresh)).await.ok();
    sp.finish_and_clear();

    let joined = about
        .as_ref()
        .and_then(|a| a.joined_date.clone())
        .or_else(|| t.account_joined_date.clone());
    let country = about
        .as_ref()
        .and_then(|a| a.country.clone())
        .or_else(|| t.account_country.clone());
    let verified = about.as_ref().map(|a| a.is_verified).unwrap_or(t.is_verified);
    let profile_url = format!("https://www.instagram.com/{}/", t.username);

    if ctx.out.json {
        ctx.out.print_json(&json!({
            "target": t,
            "profile_url": profile_url,
            "is_verified": verified,
            "account_joined_date": joined,
            "account_country": country,
            "about": about,
        }));
        return Ok(());
    }

    let title_suffix = if verified { " ✓" } else { "" };
    ctx.out.section(&format!("Account Card · @{}{}", t.username, title_suffix));
    if !t.full_name.trim().is_empty() {
        ctx.out.kv("Name", &t.full_name);
    }
    ctx.out.kv("Username", &format!("@{}", t.username));
    ctx.out.kv(
        "Privacy",
        if t.is_private {
            tr(ctx.lang, Key::Private)
        } else {
            tr(ctx.lang, Key::Public)
        },
    );
    ctx.out.kv(
        "Metrics",
        &format!(
            "{} followers · {} following · {} posts",
            format_count(t.followers_count),
            format_count(t.following_count),
            format_count(t.media_count)
        ),
    );
    ctx.out.kv("Date Joined", joined.as_deref().unwrap_or("—"));
    ctx.out.kv("Country", country.as_deref().unwrap_or("—"));
    ctx.out.kv("Profile URL", &profile_url);

    let bio = t.biography.trim();
    if !bio.is_empty() {
        println!();
        ctx.out.kv("Bio", &bio.replace('\n', " / "));
    }

    if let Ok(matrix) = crate::output::qr::encode(&profile_url) {
        println!();
        for row in crate::output::qr::render_cli_lines(
            &matrix,
            ctx.out.caps.unicode,
            ctx.out.caps.ansi_enabled(),
        ) {
            println!("  {}", row);
        }
        println!();
    }

    if let Some(warn) = about.as_ref().and_then(|a| a.warning.as_deref()) {
        if !warn.is_empty() {
            ctx.out.warn(warn);
        }
    }
    Ok(())
}

async fn cmd_remove(ctx: &AppCtx, target: String, yes: bool) -> Result<(), ApiError> {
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

async fn cmd_check(ctx: &AppCtx, target: Option<String>, all: bool) -> Result<(), ApiError> {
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

async fn cmd_sync(ctx: &AppCtx, target: String, watch: bool) -> Result<(), ApiError> {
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

async fn cmd_set_status(
    ctx: &AppCtx,
    target: String,
    status: &str,
    verb: &str,
) -> Result<(), ApiError> {
    let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
    let resp = with_auth(ctx, || ctx.api.set_target_status(&t.id, status)).await?;
    if ctx.out.json {
        ctx.out.print_json(&resp);
    } else {
        ctx.out.ok(&format!("{} @{}", verb, t.username));
    }
    Ok(())
}

async fn cmd_turbo(ctx: &AppCtx, target: String, enabled: bool) -> Result<(), ApiError> {
    let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
    let resp = with_auth(ctx, || ctx.api.set_target_turbo(&t.id, enabled)).await?;
    if ctx.out.json {
        ctx.out.print_json(&resp);
    } else {
        ctx.out.ok(&format!(
            "Turbo {} for @{}",
            if enabled { "enabled" } else { "disabled" },
            t.username
        ));
    }
    Ok(())
}

async fn cmd_interval(ctx: &AppCtx, target: String, seconds: i64) -> Result<(), ApiError> {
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

async fn cmd_policy(
    ctx: &AppCtx,
    target: String,
    session: Option<String>,
    api: Option<String>,
) -> Result<(), ApiError> {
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

async fn cmd_pool(
    ctx: &AppCtx,
    target: String,
    mode: Option<String>,
    threshold: Option<i64>,
    percent: Option<f64>,
    digest: Option<i64>,
    cooldown: Option<i64>,
) -> Result<(), ApiError> {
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

async fn cmd_pool_flush(ctx: &AppCtx, target: String) -> Result<(), ApiError> {
    let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
    let resp = with_auth(ctx, || ctx.api.flush_target_pool(&t.id)).await?;
    if ctx.out.json {
        ctx.out.print_json(&resp);
    } else {
        ctx.out.ok(&format!("Flushed follower pool for @{}", t.username));
    }
    Ok(())
}

async fn cmd_history(ctx: &AppCtx, target: String, range: String) -> Result<(), ApiError> {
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

fn heatmap_glyph(level: u8, unicode: bool) -> char {
    if unicode {
        match level {
            0 => '·',
            1 => '░',
            2 => '▒',
            3 => '▓',
            _ => '█',
        }
    } else {
        match level {
            0 => '.',
            1 => ':',
            2 => '+',
            3 => '#',
            _ => '@',
        }
    }
}

fn cell_intensity_level(count: u32, max_cell: u32) -> u8 {
    if count == 0 || max_cell == 0 {
        return 0;
    }
    let ratio = count as f64 / max_cell as f64;
    if ratio <= 0.25 {
        1
    } else if ratio <= 0.50 {
        2
    } else if ratio <= 0.75 {
        3
    } else {
        4
    }
}

fn weekday_short_label(day_idx: usize) -> &'static str {
    const DAYS: [&str; 7] = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
    DAYS.get(day_idx).copied().unwrap_or("Mon")
}

async fn cmd_activity(
    ctx: &AppCtx,
    target: String,
    range: String,
    category: String,
    calendar: bool,
    tz_offset: Option<i32>,
) -> Result<(), ApiError> {
    let t = with_auth(ctx, || ctx.api.resolve_target(&target)).await?;
    let tz = tz_offset.unwrap_or_else(|| chrono::Local::now().offset().local_minus_utc() / 60);
    let hm = with_auth(ctx, || {
        ctx.api
            .get_target_activity_heatmap(&t.id, &range, &category, tz)
    })
    .await?;

    if ctx.out.json {
        ctx.out.print_json(&json!({
            "target": t.username,
            "heatmap": hm
        }));
        return Ok(());
    }

    let unicode = ctx.out.caps.unicode;
    ctx.out.section(&format!(
        "Activity Heatmap · @{} ({} · {} · UTC{:+})",
        t.username,
        hm.range,
        hm.category,
        hm.tz_offset_minutes / 60
    ));

    let s = &hm.summary;
    if s.total_events == 0 {
        ctx.out.warn(tr(ctx.lang, Key::ActivityNoData));
        return Ok(());
    }

    ctx.out.kv(
        tr(ctx.lang, Key::ActivityPeak),
        &format!(
            "{} {:02}:00 ({} events)",
            weekday_short_label(s.peak_day),
            s.peak_hour,
            s.peak_count
        ),
    );
    ctx.out.kv(
        tr(ctx.lang, Key::ActivityStreak),
        &format!(
            "{} active days · streak {}d (best {}d)",
            s.active_days, s.current_streak_days, s.longest_streak_days
        ),
    );
    ctx.out.kv(
        tr(ctx.lang, Key::ActivityNight),
        &format!(
            "{:.1}% · total {} (posts:{} stories:{} reposts:{} changes:{})",
            s.night_activity_pct,
            s.total_events,
            s.by_category.posts,
            s.by_category.stories,
            s.by_category.reposts,
            s.by_category.changes
        ),
    );
    println!();

    if calendar {
        println!("  {}", tr(ctx.lang, Key::ActivityCalendar));
        let days = &hm.daily_calendar;
        let show_days = days.len().min(91);
        let start = days.len().saturating_sub(show_days);
        let slice = &days[start..];
        let mut line = String::from("  ");
        for (i, d) in slice.iter().enumerate() {
            if i > 0 && i % 7 == 0 {
                println!("{}", line);
                line.clear();
                line.push_str("  ");
            }
            if i % 7 == 0 {
                line.push_str(&format!("{}  ", d.date));
            }
            line.push(heatmap_glyph(d.level, unicode));
            line.push(' ');
        }
        if line.len() > 2 {
            println!("{}", line);
        }
    } else {
        println!("      00 02 04 06 08 10 12 14 16 18 20 22");
        for day_idx in 0..7 {
            let row = hm.matrix_7x24.get(day_idx);
            let mut cells = String::with_capacity(48);
            let mut row_total = 0u32;
            for h in 0..24 {
                let cnt = row.and_then(|r| r.get(h)).copied().unwrap_or(0);
                row_total += cnt;
                let lvl = cell_intensity_level(cnt, hm.max_cell);
                cells.push(heatmap_glyph(lvl, unicode));
                cells.push(' ');
            }
            println!("  {} {} ({})", weekday_short_label(day_idx), cells, row_total);
        }
    }

    println!(
        "\n  Scale: {} 0   {} low   {} med   {} high   {} peak (max {})",
        heatmap_glyph(0, unicode),
        heatmap_glyph(1, unicode),
        heatmap_glyph(2, unicode),
        heatmap_glyph(3, unicode),
        heatmap_glyph(4, unicode),
        hm.max_cell
    );
    Ok(())
}

async fn cmd_logs(ctx: &AppCtx, target: String, limit: usize) -> Result<(), ApiError> {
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
