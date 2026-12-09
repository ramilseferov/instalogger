use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, Padding, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{tr, Key};
use crate::theme::Palette;
use crate::tui::app::App;
use crate::tui::layout::Breakpoint;

const RANGE_LABELS: [&str; 4] = ["30d", "90d", "1y", "all"];
const CATEGORY_LABELS: [&str; 5] = ["all", "posts", "stories", "reposts", "changes"];
const WEEKDAYS: [&str; 7] = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];

fn glyph_for_level(level: u8, unicode: bool) -> &'static str {
    if unicode {
        match level {
            0 => "·",
            1 => "░",
            2 => "▒",
            3 => "▓",
            _ => "█",
        }
    } else {
        match level {
            0 => ".",
            1 => ":",
            2 => "+",
            3 => "#",
            _ => "@",
        }
    }
}

fn style_for_level(level: u8, p: &Palette) -> Style {
    match level {
        0 => p.style_muted(),
        1 => Style::default().fg(p.text_primary),
        2 => Style::default().fg(p.accent),
        3 => Style::default().fg(p.success),
        _ => Style::default().fg(p.warning).add_modifier(Modifier::BOLD),
    }
}

fn level_from_count(count: u32, max_cell: u32) -> u8 {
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

pub(super) fn render_activity(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let l = app.lang;
    let p = &app.palette;
    let range_lbl = RANGE_LABELS[app.detail_activity_range_idx.min(3)];
    let cat_lbl = CATEGORY_LABELS[app.detail_activity_cat_idx.min(4)];
    let mode_lbl = if app.detail_activity_calendar {
        tr(l, Key::ActivityCalendar)
    } else {
        tr(l, Key::ActivityMatrix)
    };

    let Some(ref hm) = app.detail_activity else {
        let block = Block::default()
            .borders(Borders::ALL)
            .border_style(p.style_border(true))
            .title(format!(" {} · {} · {} ", tr(l, Key::TabActivity), range_lbl, cat_lbl));
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::ActivityNoData)))
                .style(p.style_muted())
                .block(block),
            area,
        );
        return;
    };

    let kpi_h = if bp == Breakpoint::Compact { 6 } else { 5 };
    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(kpi_h), Constraint::Min(9)])
        .split(area);

    let s = &hm.summary;
    let peak_day = WEEKDAYS.get(s.peak_day).copied().unwrap_or("Mon");
    let kpi_lines = vec![
        Line::from(vec![
            Span::styled(format!("{}: ", tr(l, Key::ActivityPeak)), p.style_muted()),
            Span::styled(
                format!("{} {:02}:00 ({})   ", peak_day, s.peak_hour, s.peak_count),
                Style::default().fg(p.warning).add_modifier(Modifier::BOLD),
            ),
            Span::styled(format!("{}: ", tr(l, Key::ActivityStreak)), p.style_muted()),
            Span::styled(
                format!("{}d / best {}d ({}d active)   ", s.current_streak_days, s.longest_streak_days, s.active_days),
                Style::default().fg(p.success).add_modifier(Modifier::BOLD),
            ),
            Span::styled(format!("{}: ", tr(l, Key::ActivityNight)), p.style_muted()),
            Span::styled(
                format!("{:.1}%", s.night_activity_pct),
                Style::default().fg(p.accent).add_modifier(Modifier::BOLD),
            ),
        ]),
        Line::from(vec![
            Span::styled("Total: ", p.style_muted()),
            Span::styled(
                format!("{}  ", s.total_events),
                Style::default().fg(p.text_primary).add_modifier(Modifier::BOLD),
            ),
            Span::styled(
                format!(
                    "Posts:{} · Stories:{} · Reposts:{} · Changes:{} · UTC{:+}",
                    s.by_category.posts,
                    s.by_category.stories,
                    s.by_category.reposts,
                    s.by_category.changes,
                    hm.tz_offset_minutes / 60
                ),
                p.style_muted(),
            ),
        ]),
    ];

    f.render_widget(
        Paragraph::new(kpi_lines)
            .block(
                Block::default()
                    .borders(Borders::ALL)
                    .border_style(p.style_border(false))
                    .padding(Padding::new(1, 1, 0, 0))
                    .title(format!(
                        " {} · [{}] · [{}] · {} ",
                        tr(l, Key::TabActivity),
                        range_lbl,
                        cat_lbl,
                        mode_lbl
                    )),
            )
            .wrap(Wrap { trim: true }),
        chunks[0],
    );

    let grid_block = Block::default()
        .borders(Borders::ALL)
        .border_style(p.style_border(true))
        .padding(Padding::new(1, 1, 0, 0))
        .title(format!(
            " {} · [[/]] Range · [f] Category · [v] View ",
            mode_lbl
        ));

    if s.total_events == 0 {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::ActivityNoData)))
                .style(p.style_muted())
                .block(grid_block),
            chunks[1],
        );
        return;
    }

    let unicode = p.unicode;
    let mut lines: Vec<Line<'static>> = Vec::new();

    if app.detail_activity_calendar {
        let days = &hm.daily_calendar;
        let max_rows = chunks[1].height.saturating_sub(5) as usize;
        let max_days = (max_rows.max(4) * 7).min(days.len());
        let start = days.len().saturating_sub(max_days);
        let slice = &days[start..];

        let mut header_spans = vec![Span::styled("Date        ", p.style_muted())];
        for d in WEEKDAYS {
            header_spans.push(Span::styled(format!("{} ", d), p.style_muted()));
        }
        lines.push(Line::from(header_spans));

        for week in slice.chunks(7) {
            let label = week.first().map(|d| d.date.as_str()).unwrap_or("—");
            let mut spans = vec![Span::styled(format!("{:<11} ", label), p.style_muted())];
            let mut wk_total = 0u32;
            for day in week {
                wk_total += day.total;
                let g = glyph_for_level(day.level, unicode);
                spans.push(Span::styled(
                    format!(" {}  ", g),
                    style_for_level(day.level, p),
                ));
            }
            spans.push(Span::styled(format!(" ({})", wk_total), p.style_muted()));
            lines.push(Line::from(spans));
        }
    } else {
        let compact_cols = chunks[1].width < 64;
        if compact_cols {
            lines.push(Line::from(Span::styled(
                "     00 04 08 12 16 20",
                p.style_muted(),
            )));
        } else {
            lines.push(Line::from(Span::styled(
                "     00 02 04 06 08 10 12 14 16 18 20 22",
                p.style_muted(),
            )));
        }

        for (day_idx, day_name) in WEEKDAYS.iter().enumerate() {
            let row = hm.matrix_7x24.get(day_idx);
            let mut spans = vec![Span::styled(format!("{:<4} ", day_name), p.style_muted())];
            let mut row_total = 0u32;
            for h in 0..24 {
                let cnt = row.and_then(|r| r.get(h)).copied().unwrap_or(0);
                row_total += cnt;
                let lvl = level_from_count(cnt, hm.max_cell);
                let g = glyph_for_level(lvl, unicode);
                if compact_cols {
                    spans.push(Span::styled(g.to_string(), style_for_level(lvl, p)));
                } else {
                    spans.push(Span::styled(format!("{} ", g), style_for_level(lvl, p)));
                }
            }
            spans.push(Span::styled(format!(" ({})", row_total), p.style_muted()));
            lines.push(Line::from(spans));
        }
    }

    lines.push(Line::from(""));
    lines.push(Line::from(vec![
        Span::styled("Scale: ", p.style_muted()),
        Span::styled(format!("{} 0  ", glyph_for_level(0, unicode)), style_for_level(0, p)),
        Span::styled(format!("{} low  ", glyph_for_level(1, unicode)), style_for_level(1, p)),
        Span::styled(format!("{} med  ", glyph_for_level(2, unicode)), style_for_level(2, p)),
        Span::styled(format!("{} high  ", glyph_for_level(3, unicode)), style_for_level(3, p)),
        Span::styled(
            format!("{} peak (max {})", glyph_for_level(4, unicode), hm.max_cell),
            style_for_level(4, p),
        ),
    ]));

    f.render_widget(Paragraph::new(lines).block(grid_block), chunks[1]);
}
