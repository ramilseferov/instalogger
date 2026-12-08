use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::symbols::Marker;
use ratatui::text::{Line, Span};
use ratatui::widgets::{Axis, Block, Borders, Chart, Dataset, GraphType, List, ListItem, ListState, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{tr, Key};
use crate::output::table::truncate_display;
use crate::output::{format_bytes, format_count, format_relative_time};
use crate::tui::app::*;
use crate::tui::layout::Breakpoint;
use crate::tui::widgets::progress_spans;

use super::on_off;

pub(super) fn render_profile_detail(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(3), Constraint::Min(6), Constraint::Length(1)])
        .split(area);

    let uname = app
        .detail_target
        .as_ref()
        .map(|t| format!("@{}", t.username))
        .unwrap_or_else(|| "Profile".into());

    let l = app.lang;
    let mut tab_spans = vec![Span::styled(format!(" {}  ", uname), app.palette.style_accent())];
    for t in ProfileTab::ALL {
        let active = t == app.detail_tab;
        tab_spans.push(Span::styled(
            format!(" {} ", t.title(l)),
            if active { app.palette.style_selected() } else { app.palette.style_muted() },
        ));
    }
    f.render_widget(
        Paragraph::new(Line::from(tab_spans)).block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(app.palette.style_border(false)),
        ),
        chunks[0],
    );

    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(" {} · {} ", uname, app.detail_tab.title(l)));
    let inner = block.inner(chunks[1]);
    f.render_widget(block, chunks[1]);

    if let Some(ref t) = app.detail_target {
        match app.detail_tab {
            ProfileTab::Overview => {
                let ranges = ["24h", "7d", "30d", "all"];
                let mode_labels = [tr(l, Key::All), tr(l, Key::LblFollowers), tr(l, Key::LblFollowing)];
                let mode_idx = app.detail_chart_mode.min(2);
                let ov_chunks = Layout::default()
                    .direction(Direction::Vertical)
                    .constraints([
                        Constraint::Length(6),
                        Constraint::Min(6),
                        Constraint::Length(1),
                    ])
                    .split(inner);

                let summary_lines = vec![
                    Line::from(vec![
                        Span::styled(format!("  @{} ", t.username), app.palette.style_accent()),
                        Span::styled(t.full_name.clone(), app.palette.style_muted()),
                    ]),
                    Line::from(Span::styled(
                        format!(
                            "  {}",
                            truncate_display(
                                &t.biography.replace('\n', " / "),
                                ov_chunks[0].width.saturating_sub(4) as usize
                            )
                        ),
                        app.palette.style_muted(),
                    )),
                    Line::from(""),
                    Line::from(format!(
                        "  {}: {}  ·  {}: {}  ·  {}: {}",
                        tr(l, Key::LblFollowers),
                        format_count(t.followers_count),
                        tr(l, Key::LblFollowing),
                        format_count(t.following_count),
                        tr(l, Key::LblPosts),
                        format_count(t.media_count)
                    )),
                    Line::from(format!(
                        "  {}: {}  ·  {}: {}  ·  {}: {}s {}",
                        tr(l, Key::Status),
                        t.status,
                        tr(l, Key::LblPrivacy),
                        if t.is_private { tr(l, Key::Private) } else { tr(l, Key::Public) },
                        tr(l, Key::LblInterval),
                        t.check_interval_seconds,
                        if t.turbo_mode { "(Turbo)" } else { "" }
                    )),
                ];
                f.render_widget(Paragraph::new(summary_lines).wrap(Wrap { trim: false }), ov_chunks[0]);

                let pts = &app.detail_history;
                if pts.is_empty() {
                    let empty_chart = Paragraph::new(format!("\n  {}", tr(l, Key::LblNoGrowthData)))
                    .style(app.palette.style_muted())
                    .block(
                        Block::default()
                            .borders(Borders::ALL)
                            .border_style(app.palette.style_border(false))
                            .title(format!(
                                " {} ({}) · {} ",
                                tr(l, Key::LblGrowthChart),
                                ranges[app.detail_range_idx.min(3)],
                                mode_labels[mode_idx]
                            )),
                    )
                    .wrap(Wrap { trim: true });
                    f.render_widget(empty_chart, ov_chunks[1]);
                } else {
                    let raw_f_pts: Vec<(f64, f64)> = if pts.len() == 1 {
                        vec![
                            (0.0, pts[0].followers_count as f64),
                            (1.0, pts[0].followers_count as f64),
                        ]
                    } else {
                        pts.iter()
                            .enumerate()
                            .map(|(i, p)| (i as f64, p.followers_count as f64))
                            .collect()
                    };
                    let raw_g_pts: Vec<(f64, f64)> = if pts.len() == 1 {
                        vec![
                            (0.0, pts[0].following_count as f64),
                            (1.0, pts[0].following_count as f64),
                        ]
                    } else {
                        pts.iter()
                            .enumerate()
                            .map(|(i, p)| (i as f64, p.following_count as f64))
                            .collect()
                    };

                    let include_f = mode_idx == 0 || mode_idx == 1;
                    let include_g = (mode_idx == 0 || mode_idx == 2)
                        && pts.iter().any(|p| p.following_count > 0);
                    let dual_normalized = include_f && include_g;

                    let series_bounds = |s: &[(f64, f64)]| -> (f64, f64) {
                        let mut mn = f64::MAX;
                        let mut mx = f64::MIN;
                        for &(_, y) in s {
                            mn = mn.min(y);
                            mx = mx.max(y);
                        }
                        if mn == f64::MAX {
                            (0.0, 0.0)
                        } else {
                            (mn, mx)
                        }
                    };
                    let normalize_series = |s: &[(f64, f64)], mn: f64, mx: f64| -> Vec<(f64, f64)> {
                        let span = mx - mn;
                        s.iter()
                            .map(|&(x, y)| {
                                let ny = if span.abs() < f64::EPSILON {
                                    50.0
                                } else {
                                    10.0 + ((y - mn) / span) * 80.0
                                };
                                (x, ny)
                            })
                            .collect()
                    };

                    let (f_min, f_max) = series_bounds(&raw_f_pts);
                    let (g_min, g_max) = series_bounds(&raw_g_pts);

                    let f_pts: Vec<(f64, f64)> = if dual_normalized {
                        normalize_series(&raw_f_pts, f_min, f_max)
                    } else {
                        raw_f_pts
                    };
                    let g_pts: Vec<(f64, f64)> = if dual_normalized {
                        normalize_series(&raw_g_pts, g_min, g_max)
                    } else {
                        raw_g_pts
                    };

                    let fmt_exact_num = |n: i64| -> String {
                        let sign = if n < 0 { "-" } else { "" };
                        let s = n.abs().to_string();
                        let mut out = String::with_capacity(s.len() + s.len() / 3);
                        for (idx, ch) in s.chars().rev().enumerate() {
                            if idx > 0 && idx % 3 == 0 {
                                out.push(',');
                            }
                            out.push(ch);
                        }
                        format!("{}{}", sign, out.chars().rev().collect::<String>())
                    };

                    let (lo, hi, y_labels) = if dual_normalized {
                        (
                            0.0,
                            100.0,
                            vec![Span::raw("min"), Span::raw("mid"), Span::raw("max")],
                        )
                    } else {
                        let (mut y_min, mut y_max) = if include_f {
                            (f_min, f_max)
                        } else if include_g {
                            (g_min, g_max)
                        } else {
                            (0.0, 10.0)
                        };
                        if y_min == f64::MAX {
                            y_min = 0.0;
                            y_max = 10.0;
                        }
                        let span = (y_max - y_min).max(2.0);
                        let pad = (span * 0.12).max(1.0);
                        let lo_v = (y_min - pad).max(0.0);
                        let hi_v = (y_max + pad).max(lo_v + 2.0);
                        let mid_v = (lo_v + hi_v) / 2.0;
                        let use_exact = (hi_v - lo_v) < 50_000.0;
                        let fmt_tick = |v: f64| -> String {
                            let iv = v.round() as i64;
                            if use_exact {
                                fmt_exact_num(iv)
                            } else {
                                format_count(iv)
                            }
                        };
                        (
                            lo_v,
                            hi_v,
                            vec![
                                Span::raw(fmt_tick(lo_v)),
                                Span::raw(fmt_tick(mid_v)),
                                Span::raw(fmt_tick(hi_v)),
                            ],
                        )
                    };

                    let f_first = pts.first().map(|p| p.followers_count).unwrap_or(0);
                    let f_last = pts.last().map(|p| p.followers_count).unwrap_or(0);
                    let f_delta = f_last - f_first;
                    let f_sign = if f_delta >= 0 { "+" } else { "" };

                    let g_first = pts.first().map(|p| p.following_count).unwrap_or(0);
                    let g_last = pts.last().map(|p| p.following_count).unwrap_or(0);
                    let g_delta = g_last - g_first;
                    let g_sign = if g_delta >= 0 { "+" } else { "" };

                    let marker = if app.palette.unicode {
                        Marker::Braille
                    } else {
                        Marker::Dot
                    };
                    let mut datasets = Vec::new();
                    if include_f {
                        let f_name = if dual_normalized {
                            format!(
                                "{} {}..{} ({}{})",
                                tr(l, Key::LblFollowers),
                                fmt_exact_num(f_min.round() as i64),
                                fmt_exact_num(f_max.round() as i64),
                                f_sign,
                                f_delta
                            )
                        } else {
                            format!("{} ({}{})", tr(l, Key::LblFollowers), f_sign, f_delta)
                        };
                        datasets.push(
                            Dataset::default()
                                .name(f_name)
                                .marker(marker)
                                .graph_type(GraphType::Line)
                                .style(Style::default().fg(app.palette.success))
                                .data(&f_pts),
                        );
                    }
                    if include_g {
                        let g_name = if dual_normalized {
                            format!(
                                "{} {}..{} ({}{})",
                                tr(l, Key::LblFollowing),
                                fmt_exact_num(g_min.round() as i64),
                                fmt_exact_num(g_max.round() as i64),
                                g_sign,
                                g_delta
                            )
                        } else {
                            format!("{} ({}{})", tr(l, Key::LblFollowing), g_sign, g_delta)
                        };
                        datasets.push(
                            Dataset::default()
                                .name(g_name)
                                .marker(marker)
                                .graph_type(GraphType::Line)
                                .style(Style::default().fg(app.palette.accent))
                                .data(&g_pts),
                        );
                    }

                    let fmt_axis_ts = |raw: &str| -> String {
                        if ranges[app.detail_range_idx.min(3)] == "24h" && raw.len() >= 16 {
                            raw[11..16].to_string()
                        } else if raw.len() >= 10 {
                            raw[5..10].to_string()
                        } else {
                            raw.chars().take(8).collect()
                        }
                    };
                    let x_start = fmt_axis_ts(&pts[0].recorded_at);
                    let x_mid = fmt_axis_ts(&pts[pts.len() / 2].recorded_at);
                    let x_end = fmt_axis_ts(&pts[pts.len() - 1].recorded_at);
                    let x_max = (f_pts.len().saturating_sub(1).max(1)) as f64;

                    let chart_title = format!(
                        " {} ({}) · {}{} · {} {}{} · {} {}{} · {} pts ",
                        tr(l, Key::LblGrowthChart),
                        ranges[app.detail_range_idx.min(3)],
                        mode_labels[mode_idx],
                        if dual_normalized { " (scaled)" } else { "" },
                        tr(l, Key::LblFollowers),
                        f_sign,
                        f_delta,
                        tr(l, Key::LblFollowing),
                        g_sign,
                        g_delta,
                        pts.len()
                    );
                    let chart = Chart::new(datasets)
                        .block(
                            Block::default()
                                .borders(Borders::ALL)
                                .border_style(app.palette.style_border(false))
                                .title(truncate_display(
                                    &chart_title,
                                    ov_chunks[1].width.saturating_sub(2) as usize,
                                )),
                        )
                        .x_axis(
                            Axis::default()
                                .style(app.palette.style_muted())
                                .bounds([0.0, x_max])
                                .labels(vec![
                                    Span::raw(x_start),
                                    Span::raw(x_mid),
                                    Span::raw(x_end),
                                ]),
                        )
                        .y_axis(
                            Axis::default()
                                .style(app.palette.style_muted())
                                .bounds([lo, hi])
                                .labels(y_labels),
                        );
                    f.render_widget(chart, ov_chunks[1]);
                }

                f.render_widget(
                    Paragraph::new(Span::styled(
                        "  [c] Check  [s] Sync Media  [[ / ]] Range  [m] Metric (Both/Followers/Following)  [←/→] Tabs",
                        app.palette.style_muted(),
                    )),
                    ov_chunks[2],
                );
            }
            ProfileTab::Media => {
                let m_chunks = Layout::default()
                    .direction(Direction::Vertical)
                    .constraints([Constraint::Length(1), Constraint::Min(3)])
                    .split(inner);
                let filter_labels = [
                    tr(l, Key::All),
                    tr(l, Key::LblPosts),
                    "Reels",
                    "Stories",
                    "Highlights",
                    tr(l, Key::LblVanished),
                ];
                let fl = filter_labels[app.detail_media_filter.min(5)];
                let filtered = app.filtered_detail_media();
                let search_part = if app.detail_media_search.trim().is_empty() {
                    String::new()
                } else {
                    format!(" · /\"{}\"", truncate_display(&app.detail_media_search, 16))
                };
                let bar = format!(
                    "  {}: [{}]{} ({}/{})  [Enter] View  [f] {}  [/] {}  [d] Del",
                    tr(l, Key::Filter),
                    fl,
                    search_part,
                    filtered.len(),
                    app.detail_media.len(),
                    tr(l, Key::Filter),
                    tr(l, Key::Search)
                );
                f.render_widget(
                    Paragraph::new(Span::styled(
                        truncate_display(&bar, m_chunks[0].width as usize),
                        app.palette.style_muted(),
                    )),
                    m_chunks[0],
                );

                if filtered.is_empty() {
                    f.render_widget(
                        Paragraph::new(format!("\n  {}", tr(app.lang, Key::EmptyMedia)))
                            .style(app.palette.style_muted()),
                        m_chunks[1],
                    );
                } else {
                    let cap_w = m_chunks[1].width.saturating_sub(48) as usize;
                    let items: Vec<ListItem> = filtered
                        .iter()
                        .map(|m| {
                            let tag = if m.is_vanished { " [VANISHED]" } else { "" };
                            let cap = m
                                .caption
                                .as_deref()
                                .unwrap_or("")
                                .replace('\n', " ");
                            let cap_disp = if cap_w >= 8 && !cap.is_empty() {
                                format!("  {}", truncate_display(&cap, cap_w))
                            } else {
                                String::new()
                            };
                            ListItem::new(Line::from(vec![
                                Span::styled(
                                    format!("  [{:<9}] ", truncate_display(&m.media_type, 9)),
                                    Style::default().fg(app.palette.accent),
                                ),
                                Span::styled(
                                    format!("{:<15} ", truncate_display(&m.id, 15)),
                                    Style::default().fg(app.palette.text_primary),
                                ),
                                Span::styled(
                                    format!("{:>8}  {:<9}", format_bytes(m.file_size_bytes.max(0) as u64), truncate_display(&m.download_status, 9)),
                                    app.palette.style_muted(),
                                ),
                                Span::styled(
                                    tag,
                                    Style::default().fg(app.palette.danger).add_modifier(Modifier::BOLD),
                                ),
                                Span::styled(cap_disp, app.palette.style_muted()),
                            ]))
                        })
                        .collect();
                    let mut st = ListState::default();
                    st.select(Some(app.detail_media_sel.min(items.len().saturating_sub(1))));
                    f.render_stateful_widget(
                        List::new(items).highlight_style(app.palette.style_selected()),
                        m_chunks[1],
                        &mut st,
                    );
                }
            }
            ProfileTab::Avatars => {
                if app.detail_avatars.is_empty() {
                    f.render_widget(
                        Paragraph::new(format!("\n  {}", tr(l, Key::LblNoAvatars)))
                            .style(app.palette.style_muted())
                            .wrap(Wrap { trim: true }),
                        inner,
                    );
                } else {
                    let a_chunks = Layout::default()
                        .direction(Direction::Vertical)
                        .constraints([Constraint::Length(1), Constraint::Min(3)])
                        .split(inner);
                    f.render_widget(
                        Paragraph::new(Span::styled(
                            format!("  {} {}   [Enter] Preview   [d] Del", app.detail_avatars.len(), tr(l, Key::TabAvatars)),
                            app.palette.style_muted(),
                        )),
                        a_chunks[0],
                    );
                    let items: Vec<ListItem> = app
                        .detail_avatars
                        .iter()
                        .map(|a| ListItem::new(format!("  {}", a.rsplit('/').next().unwrap_or(a))))
                        .collect();
                    let mut st = ListState::default();
                    st.select(Some(app.detail_avatars_sel.min(items.len() - 1)));
                    f.render_stateful_widget(
                        List::new(items).highlight_style(app.palette.style_selected()),
                        a_chunks[1],
                        &mut st,
                    );
                }
            }
            ProfileTab::Followers => {
                let f_chunks = Layout::default()
                    .direction(Direction::Vertical)
                    .constraints([Constraint::Length(1), Constraint::Min(3)])
                    .split(inner);

                let tabs = [
                    format!("{} ({})", tr(l, Key::LblFollowers), app.detail_rels.followers.len()),
                    format!("{} ({})", tr(l, Key::LblFollowing), app.detail_rels.following.len()),
                    format!("{} ({})", tr(l, Key::LblAudits), app.detail_rels.audits.len()),
                ];
                let mut hdr = vec![Span::raw("  ")];
                for (i, lbl) in tabs.iter().enumerate() {
                    if i > 0 {
                        hdr.push(Span::styled(" | ", app.palette.style_muted()));
                    }
                    hdr.push(Span::styled(
                        format!(" {} ", lbl),
                        if i == app.detail_rels_kind {
                            app.palette.style_selected()
                        } else {
                            app.palette.style_muted()
                        },
                    ));
                }
                if !app.detail_rels_search.trim().is_empty() {
                    hdr.push(Span::styled(
                        format!("  /\"{}\"", truncate_display(&app.detail_rels_search, 14)),
                        app.palette.style_accent(),
                    ));
                }
                hdr.push(Span::styled(
                    format!("   [f] {}  [/] {}  [s] Sync", tr(l, Key::Filter), tr(l, Key::Search)),
                    app.palette.style_muted(),
                ));
                f.render_widget(Paragraph::new(Line::from(hdr)), f_chunks[0]);

                let items: Vec<ListItem> = match app.detail_rels_kind {
                    0 => app
                        .filtered_detail_followers()
                        .iter()
                        .map(|u| ListItem::new(format!("  @{:<20} {}", u.username, u.full_name)))
                        .collect(),
                    1 => app
                        .filtered_detail_following()
                        .iter()
                        .map(|u| ListItem::new(format!("  @{:<20} {}", u.username, u.full_name)))
                        .collect(),
                    _ => app
                        .filtered_detail_audits()
                        .iter()
                        .map(|a| {
                            ListItem::new(format!(
                                "  {:<16} @{:<18} {}",
                                a.event_type,
                                a.username,
                                format_relative_time(Some(&a.timestamp))
                            ))
                        })
                        .collect(),
                };
                if items.is_empty() {
                    let msg = match app.detail_rels_kind {
                        0 => tr(l, Key::LblNoFollowers),
                        1 => tr(l, Key::LblNoFollowing),
                        _ => tr(l, Key::LblNoAudits),
                    };
                    f.render_widget(
                        Paragraph::new(format!("\n  {}", msg))
                            .style(app.palette.style_muted())
                            .wrap(Wrap { trim: true }),
                        f_chunks[1],
                    );
                } else {
                    let mut st = ListState::default();
                    st.select(Some(app.detail_rels_sel.min(items.len() - 1)));
                    f.render_stateful_widget(
                        List::new(items).highlight_style(app.palette.style_selected()),
                        f_chunks[1],
                        &mut st,
                    );
                }
            }
            ProfileTab::Comments => {
                let b = &app.detail_batch_comments;
                let has_batch = b.running || b.total_posts > 0;
                let c_chunks = Layout::default()
                    .direction(Direction::Vertical)
                    .constraints([
                        Constraint::Length(if has_batch { 3 } else { 2 }),
                        Constraint::Min(3),
                    ])
                    .split(inner);

                let post_lbl = app
                    .detail_comments_post_filter
                    .as_deref()
                    .map(|sc| format!("/p/{}", sc))
                    .unwrap_or_else(|| tr(l, Key::LblAllPosts).into());
                let filter_labels = [
                    tr(l, Key::All),
                    tr(l, Key::LblDeleted),
                    tr(l, Key::LblReplies),
                    tr(l, Key::LblTracked),
                ];
                let fl = filter_labels[app.detail_comments_filter.min(3)];
                let filtered = app.filtered_detail_comments();
                let search_lbl = if app.detail_comments_search.trim().is_empty() {
                    String::new()
                } else {
                    format!(" · /\"{}\"", truncate_display(&app.detail_comments_search, 14))
                };

                let mut hdr_lines = Vec::new();
                if has_batch {
                    let pct = if b.total_posts > 0 {
                        ((b.processed_posts * 100) / b.total_posts).min(100) as u8
                    } else {
                        0
                    };
                    let mut bar_spans = vec![Span::styled("  Batch: ", app.palette.style_accent())];
                    bar_spans.extend(progress_spans(&app.palette, pct, 16, b.running && pct == 0, app.tick_count));
                    bar_spans.push(Span::styled(
                        format!(
                            " {}/{} posts · {} comments {}",
                            b.processed_posts,
                            b.total_posts,
                            b.total_comments_collected,
                            if b.running { "(Running · [X] Cancel)" } else { "(Done)" }
                        ),
                        Style::default().fg(app.palette.text_primary),
                    ));
                    hdr_lines.push(Line::from(bar_spans));
                }
                hdr_lines.push(Line::from(vec![
                    Span::styled(format!("  Post: [{}] ", post_lbl), app.palette.style_accent()),
                    Span::styled(format!("Filter: [{}]{} ", fl, search_lbl), Style::default().fg(app.palette.text_primary)),
                    Span::styled(
                        format!("({}/{})", filtered.len(), app.detail_comments.len()),
                        app.palette.style_muted(),
                    ),
                ]));
                hdr_lines.push(Line::from(Span::styled(
                    truncate_display(
                        "  [p] Post  [s] Sync  [A] Archive All  [X] Cancel  [f] Filter  [/] Search  [t] Track Author  [e] Export  [Enter] Detail",
                        c_chunks[0].width as usize,
                    ),
                    app.palette.style_muted(),
                )));
                f.render_widget(Paragraph::new(hdr_lines), c_chunks[0]);

                if filtered.is_empty() {
                    f.render_widget(
                        Paragraph::new(format!("\n  {}", tr(app.lang, Key::EmptyComments)))
                            .style(app.palette.style_muted()),
                        c_chunks[1],
                    );
                } else {
                    let tracked_set: std::collections::HashSet<String> = app
                        .trackers
                        .iter()
                        .filter(|tk| tk.enabled)
                        .map(|tk| tk.tracked_username.trim().trim_start_matches('@').to_ascii_lowercase())
                        .collect();
                    let w = c_chunks[1].width.saturating_sub(4) as usize;
                    let show_post = app.detail_comments_post_filter.is_none();
                    let items: Vec<ListItem> = filtered
                        .iter()
                        .map(|c| {
                            let reply_arrow = if c.parent_comment_id.is_some() {
                                if app.palette.unicode { "  ↳ " } else { "  -> " }
                            } else {
                                "  "
                            };
                            let is_tracked = tracked_set
                                .contains(&c.author_username.trim().trim_start_matches('@').to_ascii_lowercase());
                            let author_style = if is_tracked {
                                Style::default().fg(app.palette.warning).add_modifier(Modifier::BOLD)
                            } else {
                                app.palette.style_accent()
                            };
                            let has_media = c.media_url.as_deref().is_some_and(|u| !u.is_empty())
                                || c.media_type.as_deref().is_some_and(|m| !m.is_empty());
                            let like_sym = if app.palette.unicode { "♥" } else { "L:" };
                            let meta_tail = format!(
                                " {}{}{}",
                                like_sym,
                                c.like_count,
                                if has_media { " [Media/GIF]" } else { "" }
                            );
                            let post_tag = if show_post && !c.post_id.is_empty() {
                                format!("[{}] ", truncate_display(&c.post_id, 10))
                            } else {
                                String::new()
                            };
                            let reserved = reply_arrow.len()
                                + c.author_username.len()
                                + post_tag.len()
                                + meta_tail.len()
                                + if c.is_deleted { 12 } else { 4 };
                            let txt_w = w.saturating_sub(reserved).max(12);
                            let mut spans = vec![Span::styled(reply_arrow, app.palette.style_muted())];
                            if c.is_deleted {
                                spans.push(Span::styled(
                                    "[DELETED] ",
                                    Style::default().fg(app.palette.danger).add_modifier(Modifier::BOLD),
                                ));
                            }
                            if !post_tag.is_empty() {
                                spans.push(Span::styled(post_tag, app.palette.style_muted()));
                            }
                            spans.push(Span::styled(format!("@{}", c.author_username), author_style));
                            spans.push(Span::styled(": ", app.palette.style_muted()));
                            spans.push(Span::styled(
                                truncate_display(&c.text.replace('\n', " "), txt_w),
                                Style::default().fg(app.palette.text_primary),
                            ));
                            spans.push(Span::styled(meta_tail, app.palette.style_muted()));
                            ListItem::new(Line::from(spans))
                        })
                        .collect();
                    let mut st = ListState::default();
                    st.select(Some(app.detail_comments_sel.min(items.len() - 1)));
                    f.render_stateful_widget(
                        List::new(items).highlight_style(app.palette.style_selected()),
                        c_chunks[1],
                        &mut st,
                    );
                }
            }
            ProfileTab::Reposts => {
                if app.detail_reposts.is_empty() {
                    f.render_widget(Paragraph::new(format!("\n  {}", tr(app.lang, Key::EmptyReposts))).style(app.palette.style_muted()), inner);
                } else {
                    let items: Vec<ListItem> = app
                        .detail_reposts
                        .iter()
                        .map(|r| {
                            ListItem::new(format!(
                                "  @{:<16} {:<12} [{}] {}",
                                r.original_author_username,
                                r.original_shortcode,
                                r.quick_source,
                                if r.is_vanished { "Removed" } else { "Live" }
                            ))
                        })
                        .collect();
                    let mut st = ListState::default();
                    st.select(Some(app.detail_reposts_sel.min(items.len().saturating_sub(1))));
                    f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
                }
            }
            ProfileTab::Timeline => {
                if app.detail_logs.is_empty() {
                    f.render_widget(
                        Paragraph::new(format!("\n  {}", tr(l, Key::LblNoTimeline)))
                            .style(app.palette.style_muted()),
                        inner,
                    );
                } else {
                    let w = inner.width.saturating_sub(30) as usize;
                    let items: Vec<ListItem> = app
                        .detail_logs
                        .iter()
                        .map(|l_item| {
                            let change = format!("{} -> {}", l_item.old_value, l_item.new_value);
                            ListItem::new(Line::from(vec![
                                Span::styled(
                                    format!("  {:>4}  ", format_relative_time(Some(&l_item.timestamp))),
                                    app.palette.style_muted(),
                                ),
                                Span::styled(
                                    format!("{:<18} ", truncate_display(&l_item.event_type, 18)),
                                    app.palette.style_accent(),
                                ),
                                Span::styled(
                                    truncate_display(&change.replace('\n', " "), w.max(12)),
                                    Style::default().fg(app.palette.text_primary),
                                ),
                            ]))
                        })
                        .collect();
                    let mut st = ListState::default();
                    st.select(Some(app.detail_logs_sel.min(items.len() - 1)));
                    f.render_stateful_widget(
                        List::new(items).highlight_style(app.palette.style_selected()),
                        inner,
                        &mut st,
                    );
                }
            }
            ProfileTab::Policies => {
                let rows = [
                    (tr(l, Key::Status), t.status.clone()),
                    (tr(l, Key::Turbo), on_off(l, t.turbo_mode).into()),
                    (tr(l, Key::LblInterval), format!("{}s", t.check_interval_seconds)),
                    (tr(l, Key::LblSessionPolicy), t.session_policy.clone()),
                    (tr(l, Key::LblGatewayPolicy), t.api_gateway_policy.clone()),
                    (tr(l, Key::LblPoolOverride), app.detail_pool.override_mode.clone()),
                ];
                let items: Vec<ListItem> = rows
                    .iter()
                    .map(|(k, v)| {
                        ListItem::new(Line::from(vec![
                            Span::styled(format!("  {:<26} ", truncate_display(k, 26)), app.palette.style_muted()),
                            Span::styled(v.clone(), Style::default().fg(app.palette.text_primary).add_modifier(Modifier::BOLD)),
                        ]))
                    })
                    .collect();
                let mut st = ListState::default();
                st.select(Some(app.detail_policy_sel.min(items.len().saturating_sub(1))));
                f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
            }
        }
    }

    let hint = if bp == Breakpoint::Compact {
        format!("[Esc]{} [Tab] [R]{}", tr(l, Key::Back), tr(l, Key::Refresh))
    } else {
        format!(
            "[Esc] {}   [←/→ / Tab]   [Enter/Space]   [d]   [R] {}",
            tr(l, Key::Back),
            tr(l, Key::Refresh)
        )
    };
    f.render_widget(Paragraph::new(Span::styled(hint, app.palette.style_muted())), chunks[2]);
}

