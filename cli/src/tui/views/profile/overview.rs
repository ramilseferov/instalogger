use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::symbols::Marker;
use ratatui::text::{Line, Span};
use ratatui::widgets::{Axis, Block, Borders, Chart, Dataset, GraphType, Padding, Paragraph, Wrap};
use ratatui::Frame;

use crate::api::dto::Target;
use crate::i18n::{loc, t_activity_range, tr, Key};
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
    let range_lbl = t_activity_range(l, ranges[app.detail_range_idx.min(3)]);

    if app.detail_history.len() < 2 {
        let title = format!(
            " {} · [{}] · [[]/[]] {} [m] {} ",
            tr(l, Key::LblGrowthChart),
            range_lbl,
            loc(l, "Aralıq", "Range", "Период", "Aralık"),
            loc(l, "Seriya", "Series", "Серия", "Seri"),
        );
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::LblNoGrowthData)))
                .style(p.style_muted())
                .block(
                    Block::default()
                        .borders(Borders::ALL)
                        .border_style(p.style_border(true))
                        .title(title),
                ),
            area,
        );
        return;
    }

    let followers_raw: Vec<i64> = app.detail_history.iter().map(|pt| pt.followers_count).collect();
    let following_raw: Vec<i64> = app.detail_history.iter().map(|pt| pt.following_count).collect();
    let timestamps: Vec<&str> = app.detail_history.iter().map(|pt| pt.recorded_at.as_str()).collect();

    match app.detail_chart_mode {
        1 => render_single_series_chart(
            f,
            area,
            p,
            tr(l, Key::LblFollowers),
            &followers_raw,
            &timestamps,
            p.accent,
            range_lbl,
            true,
        ),
        2 => render_single_series_chart(
            f,
            area,
            p,
            tr(l, Key::LblFollowing),
            &following_raw,
            &timestamps,
            p.success,
            range_lbl,
            true,
        ),
        _ => {
            if area.width >= 96 {
                let panes = Layout::default()
                    .direction(Direction::Horizontal)
                    .constraints([Constraint::Percentage(50), Constraint::Percentage(50)])
                    .split(area);
                render_single_series_chart(
                    f,
                    panes[0],
                    p,
                    tr(l, Key::LblFollowers),
                    &followers_raw,
                    &timestamps,
                    p.accent,
                    range_lbl,
                    false,
                );
                render_single_series_chart(
                    f,
                    panes[1],
                    p,
                    tr(l, Key::LblFollowing),
                    &following_raw,
                    &timestamps,
                    p.success,
                    range_lbl,
                    true,
                );
            } else if area.height >= 12 {
                let panes = Layout::default()
                    .direction(Direction::Vertical)
                    .constraints([Constraint::Percentage(50), Constraint::Percentage(50)])
                    .split(area);
                render_single_series_chart(
                    f,
                    panes[0],
                    p,
                    tr(l, Key::LblFollowers),
                    &followers_raw,
                    &timestamps,
                    p.accent,
                    range_lbl,
                    true,
                );
                render_single_series_chart(
                    f,
                    panes[1],
                    p,
                    tr(l, Key::LblFollowing),
                    &following_raw,
                    &timestamps,
                    p.success,
                    range_lbl,
                    false,
                );
            } else {
                render_single_series_chart(
                    f,
                    area,
                    p,
                    tr(l, Key::LblFollowers),
                    &followers_raw,
                    &timestamps,
                    p.accent,
                    range_lbl,
                    true,
                );
            }
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn render_single_series_chart(
    f: &mut Frame,
    area: Rect,
    p: &crate::theme::Palette,
    label: &str,
    values: &[i64],
    timestamps: &[&str],
    color: ratatui::style::Color,
    range_lbl: &str,
    show_controls: bool,
) {
    let n = values.len();
    let (min_v, max_v) = min_max(values);
    let span = max_v - min_v;
    let first = values[0];
    let last = values[n - 1];
    let delta = last - first;
    let delta_str = if delta > 0 {
        format!("+{}", format_with_commas(delta))
    } else if delta < 0 {
        format_with_commas(delta)
    } else {
        "0".to_string()
    };

    let raw_title = if show_controls && area.width >= 58 {
        format!(
            " {} · {} ({}) · [{}] · [[]/[]] [m] ",
            label,
            fmt_axis_val(last, span),
            delta_str,
            range_lbl
        )
    } else {
        format!(" {} · {} ({}) · [{}] ", label, fmt_axis_val(last, span), delta_str, range_lbl)
    };
    let title = truncate_display(&raw_title, area.width.saturating_sub(2) as usize);

    let pts: Vec<(f64, f64)> = values
        .iter()
        .enumerate()
        .map(|(i, &v)| (i as f64, v as f64))
        .collect();
    let (y_bounds, y_labels) = single_axis_bounds(min_v, max_v);
    let x_labels = build_x_labels(timestamps, area.width);

    let marker = if p.unicode { Marker::Braille } else { Marker::Dot };
    let dataset = Dataset::default()
        .marker(marker)
        .graph_type(GraphType::Line)
        .style(Style::default().fg(color))
        .data(&pts);

    let chart = Chart::new(vec![dataset])
        .legend_position(None)
        .block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(p.style_border(true))
                .title(Span::styled(
                    title,
                    Style::default().fg(color).add_modifier(Modifier::BOLD),
                )),
        )
        .x_axis(
            Axis::default()
                .style(p.style_muted())
                .bounds([0.0, (n - 1).max(1) as f64])
                .labels(x_labels),
        )
        .y_axis(
            Axis::default()
                .style(p.style_muted())
                .bounds(y_bounds)
                .labels(y_labels),
        );

    f.render_widget(chart, area);
}

fn build_x_labels(timestamps: &[&str], area_width: u16) -> Vec<Span<'static>> {
    let n = timestamps.len();
    if n == 0 {
        return Vec::new();
    }
    let first = short_ts(timestamps[0]);
    let last = short_ts(timestamps[n - 1]);
    if area_width >= 48 && n >= 3 {
        let mid = short_ts(timestamps[n / 2]);
        vec![Span::raw(first), Span::raw(mid), Span::raw(last)]
    } else if area_width >= 28 {
        vec![Span::raw(first), Span::raw(last)]
    } else {
        vec![Span::raw(last)]
    }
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

fn single_axis_bounds(min_v: i64, max_v: i64) -> ([f64; 2], Vec<Span<'static>>) {
    let raw_span = max_v - min_v;
    let span = raw_span.max(2);
    let pad = (span as f64 * 0.12).ceil().max(1.0);
    let lo = (min_v as f64 - pad).max(0.0);
    let hi = (max_v as f64 + pad).max(lo + 2.0);
    let mid = ((lo + hi) / 2.0).round() as i64;
    let lo_i = lo.round() as i64;
    let hi_i = hi.round() as i64;
    (
        [lo, hi],
        vec![
            Span::raw(fmt_axis_val(lo_i, raw_span)),
            Span::raw(fmt_axis_val(mid, raw_span)),
            Span::raw(fmt_axis_val(hi_i, raw_span)),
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
