use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::symbols::Marker;
use ratatui::text::{Line, Span};
use ratatui::widgets::{Axis, Block, Borders, Chart, Dataset, GraphType, Padding, Paragraph, Wrap};
use ratatui::Frame;

use crate::api::dto::Target;
use crate::i18n::{tr, Key};
use crate::output::table::truncate_display;
use crate::output::{format_count, format_relative_time};
use crate::tui::app::App;
use crate::tui::layout::Breakpoint;

pub(super) fn render_overview(f: &mut Frame, area: Rect, app: &App, target: &Target, bp: Breakpoint) {
    let l = app.lang;
    let p = &app.palette;

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([
            Constraint::Length(if bp == Breakpoint::Compact { 7 } else { 6 }),
            Constraint::Min(9),
        ])
        .split(area);

    let bio = if target.biography.trim().is_empty() {
        "—".to_string()
    } else {
        truncate_display(&target.biography.replace('\n', " "), chunks[0].width.saturating_sub(6) as usize)
    };

    let info_lines = vec![
        Line::from(vec![
            Span::styled(format!("{}: ", tr(l, Key::LblFollowers)), p.style_muted()),
            Span::styled(
                format!("{}   ", format_count(target.followers_count)),
                Style::default().fg(p.accent).add_modifier(Modifier::BOLD),
            ),
            Span::styled(format!("{}: ", tr(l, Key::LblFollowing)), p.style_muted()),
            Span::styled(
                format!("{}   ", format_count(target.following_count)),
                Style::default().fg(p.success).add_modifier(Modifier::BOLD),
            ),
            Span::styled(format!("{}: ", tr(l, Key::LblPosts)), p.style_muted()),
            Span::styled(
                format!("{}   ", format_count(target.media_count)),
                Style::default().fg(p.text_primary).add_modifier(Modifier::BOLD),
            ),
            Span::styled(
                format!("· {}", format_relative_time(target.last_checked_at.as_deref())),
                p.style_muted(),
            ),
        ]),
        Line::from(vec![
            Span::styled(format!("{}: ", tr(l, Key::LblInterval)), p.style_muted()),
            Span::raw(format!("{}s   ", target.check_interval_seconds)),
            Span::styled(format!("{}: ", tr(l, Key::LblSessionPolicy)), p.style_muted()),
            Span::raw(format!("{}   ", target.session_policy)),
            Span::styled(format!("{}: ", tr(l, Key::LblGatewayPolicy)), p.style_muted()),
            Span::raw(target.api_gateway_policy.clone()),
        ]),
        Line::from(Span::styled(bio, p.style_muted())),
    ];

    f.render_widget(
        Paragraph::new(info_lines)
            .block(
                Block::default()
                    .borders(Borders::ALL)
                    .border_style(p.style_border(false))
                    .padding(Padding::new(1, 1, 0, 0))
                    .title(format!(" {} ", tr(l, Key::TabOverview))),
            )
            .wrap(Wrap { trim: true }),
        chunks[0],
    );

    render_growth_chart(f, chunks[1], app);
}

fn render_growth_chart(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;
    let ranges = ["24h", "7d", "30d", "all"];
    let range_lbl = ranges[app.detail_range_idx.min(3)];
    let mode_lbl = match app.detail_chart_mode {
        1 => tr(l, Key::LblFollowers),
        2 => tr(l, Key::LblFollowing),
        _ => tr(l, Key::All),
    };

    let chart_title = format!(
        " {} · [{}] · {} · [[]/[]] Range [m] Series ",
        tr(l, Key::LblGrowthChart),
        range_lbl,
        mode_lbl
    );

    if app.detail_history.len() < 2 {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::LblNoGrowthData)))
                .style(p.style_muted())
                .block(
                    Block::default()
                        .borders(Borders::ALL)
                        .border_style(p.style_border(true))
                        .title(chart_title),
                ),
            area,
        );
        return;
    }

    let n = app.detail_history.len();
    let max_x = (n - 1) as f64;
    let followers_raw: Vec<i64> = app.detail_history.iter().map(|pt| pt.followers_count).collect();
    let following_raw: Vec<i64> = app.detail_history.iter().map(|pt| pt.following_count).collect();

    let (f_min, f_max) = min_max(&followers_raw);
    let (g_min, g_max) = min_max(&following_raw);

    let followers_pts: Vec<(f64, f64)> = if app.detail_chart_mode == 0 {
        normalize_series(&followers_raw, f_min, f_max)
    } else {
        followers_raw
            .iter()
            .enumerate()
            .map(|(i, &v)| (i as f64, v as f64))
            .collect()
    };

    let following_pts: Vec<(f64, f64)> = if app.detail_chart_mode == 0 {
        normalize_series(&following_raw, g_min, g_max)
    } else {
        following_raw
            .iter()
            .enumerate()
            .map(|(i, &v)| (i as f64, v as f64))
            .collect()
    };

    let marker = if p.unicode { Marker::Braille } else { Marker::Dot };
    let mut datasets = Vec::new();
    if app.detail_chart_mode != 2 {
        datasets.push(
            Dataset::default()
                .name(format!(
                    "{} ({} -> {})",
                    tr(l, Key::LblFollowers),
                    fmt_axis_val(followers_raw[0], f_max - f_min),
                    fmt_axis_val(followers_raw[n - 1], f_max - f_min)
                ))
                .marker(marker)
                .graph_type(GraphType::Line)
                .style(Style::default().fg(p.accent))
                .data(&followers_pts),
        );
    }
    if app.detail_chart_mode != 1 {
        datasets.push(
            Dataset::default()
                .name(format!(
                    "{} ({} -> {})",
                    tr(l, Key::LblFollowing),
                    fmt_axis_val(following_raw[0], g_max - g_min),
                    fmt_axis_val(following_raw[n - 1], g_max - g_min)
                ))
                .marker(marker)
                .graph_type(GraphType::Line)
                .style(Style::default().fg(p.success))
                .data(&following_pts),
        );
    }

    let (y_bounds, y_labels) = match app.detail_chart_mode {
        1 => single_axis_bounds(f_min, f_max),
        2 => single_axis_bounds(g_min, g_max),
        _ => (
            [0.0, 100.0],
            vec![
                Span::raw(fmt_axis_val(f_min, f_max - f_min)),
                Span::raw(fmt_axis_val((f_min + f_max) / 2, f_max - f_min)),
                Span::raw(fmt_axis_val(f_max, f_max - f_min)),
            ],
        ),
    };

    let first_ts = short_ts(&app.detail_history[0].recorded_at);
    let mid_ts = short_ts(&app.detail_history[n / 2].recorded_at);
    let last_ts = short_ts(&app.detail_history[n - 1].recorded_at);

    let chart = Chart::new(datasets)
        .block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(p.style_border(true))
                .title(chart_title),
        )
        .x_axis(
            Axis::default()
                .style(p.style_muted())
                .bounds([0.0, max_x.max(1.0)])
                .labels(vec![
                    Span::raw(first_ts),
                    Span::raw(mid_ts),
                    Span::raw(last_ts),
                ]),
        )
        .y_axis(
            Axis::default()
                .style(p.style_muted())
                .bounds(y_bounds)
                .labels(y_labels),
        );

    f.render_widget(chart, area);
}

fn min_max(values: &[i64]) -> (i64, i64) {
    let mut lo = i64::MAX;
    let mut hi = i64::MIN;
    for &v in values {
        lo = lo.min(v);
        hi = hi.max(v);
    }
    if lo > hi {
        (0, 1)
    } else {
        (lo, hi)
    }
}

fn normalize_series(values: &[i64], min_v: i64, max_v: i64) -> Vec<(f64, f64)> {
    let span = (max_v - min_v) as f64;
    values
        .iter()
        .enumerate()
        .map(|(i, &v)| {
            let y = if span <= 0.0 {
                50.0
            } else {
                ((v - min_v) as f64 / span) * 100.0
            };
            (i as f64, y)
        })
        .collect()
}

fn single_axis_bounds(min_v: i64, max_v: i64) -> ([f64; 2], Vec<Span<'static>>) {
    let span = (max_v - min_v).max(1);
    let pad = (span as f64 * 0.08).max(1.0);
    let lo = (min_v as f64 - pad).max(0.0);
    let hi = max_v as f64 + pad;
    let mid = (min_v + max_v) / 2;
    (
        [lo, hi],
        vec![
            Span::raw(fmt_axis_val(min_v, span)),
            Span::raw(fmt_axis_val(mid, span)),
            Span::raw(fmt_axis_val(max_v, span)),
        ],
    )
}

fn fmt_axis_val(value: i64, span: i64) -> String {
    if span < 50_000 {
        format_with_commas(value)
    } else {
        format_count(value)
    }
}

fn format_with_commas(n: i64) -> String {
    let neg = n < 0;
    let digits = n.unsigned_abs().to_string();
    let mut out = String::with_capacity(digits.len() + digits.len() / 3 + 1);
    for (i, ch) in digits.chars().rev().enumerate() {
        if i > 0 && i % 3 == 0 {
            out.push(',');
        }
        out.push(ch);
    }
    if neg {
        out.push('-');
    }
    out.chars().rev().collect()
}

fn short_ts(raw: &str) -> String {
    if raw.len() >= 16 {
        raw[5..16].replace('T', " ")
    } else {
        raw.to_string()
    }
}
