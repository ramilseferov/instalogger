use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, Padding, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{loc, t_activity_cat, t_activity_range, t_weekday, tr, Key};
use crate::theme::Palette;
use crate::tui::app::App;
use crate::tui::layout::Breakpoint;

const RANGE_LABELS: [&str; 4] = ["30d", "90d", "1y", "all"];
const CATEGORY_LABELS: [&str; 5] = ["all", "posts", "stories", "reposts", "changes"];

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
    let range_lbl = t_activity_range(l, RANGE_LABELS[app.detail_activity_range_idx.min(3)]);
    let cat_lbl = t_activity_cat(l, CATEGORY_LABELS[app.detail_activity_cat_idx.min(4)]);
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

    let kpi_h = if bp == Breakpoint::Compact { 7 } else { 6 };
    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(kpi_h), Constraint::Min(9)])
        .split(area);

    let s = &hm.summary;
    let peak_day = t_weekday(l, s.peak_day);
    let day_u = loc(l, "g", "d", "д", "g");
    let chrono_lbl = match s.chronotype.as_str() {
        "early_bird" => loc(l, "Səhər Aktiv", "Early Bird", "Жаворонок", "Sabah Aktif"),
        "daytime" => loc(l, "Gündüz Aktiv", "Daytime", "Дневной", "Gündüz Aktif"),
        "evening" => loc(l, "Axşam Aktiv", "Evening", "Вечерний", "Akşam Aktif"),
        "night_owl" => loc(l, "Gecə Quşu", "Night Owl", "Сова", "Gece Kuşu"),
        _ => loc(l, "Balanslı", "Balanced", "Сбаланс.", "Dengeli"),
    };
    let trend_str = match s.trend_delta_pct {
        Some(d) if d >= 0 => format!("+{}%", d),
        Some(d) => format!("{}%", d),
        None => "—".to_string(),
    };
    let tod = &s.time_of_day;
    let tod_total = (tod.morning + tod.afternoon + tod.evening + tod.night).max(1) as f64;
    let kpi_lines = vec![
        Line::from(vec![
            Span::styled(format!("{}: ", tr(l, Key::ActivityPeak)), p.style_muted()),
            Span::styled(
                format!("{} {:02}:00 ({})   ", peak_day, s.peak_hour, s.peak_count),
                Style::default().fg(p.warning).add_modifier(Modifier::BOLD),
            ),
            Span::styled(format!("{}: ", tr(l, Key::ActivityStreak)), p.style_muted()),
            Span::styled(
                format!(
                    "{}{} / {} {}{} ({}{} {})   ",
                    s.current_streak_days,
                    day_u,
                    loc(l, "ən yaxşı", "best", "лучш.", "en iyi"),
                    s.longest_streak_days,
                    day_u,
                    s.active_days,
                    day_u,
                    loc(l, "aktiv", "active", "активн.", "aktif"),
                ),
                Style::default().fg(p.success).add_modifier(Modifier::BOLD),
            ),
            Span::styled(format!("{}: ", loc(l, "Sabitlik", "Score", "Стаб.", "İstikrar")), p.style_muted()),
            Span::styled(
                format!("{}/100 ({})", s.consistency_score, trend_str),
                Style::default().fg(p.accent).add_modifier(Modifier::BOLD),
            ),
        ]),
        Line::from(vec![
            Span::styled(
                format!("{}: ", loc(l, "Ritm", "Profile", "Профиль", "Ritim")),
                p.style_muted(),
            ),
            Span::styled(
                format!("{}   ", chrono_lbl),
                Style::default().fg(p.accent).add_modifier(Modifier::BOLD),
            ),
            Span::styled(
                format!(
                    "{}:{:.0}% · {}:{:.0}% · {}:{:.0}% · {}:{:.0}%   ",
                    loc(l, "Səh", "AM", "Утр", "Sab"),
                    (tod.morning as f64 / tod_total) * 100.0,
                    loc(l, "Gün", "PM", "Дн", "Öğl"),
                    (tod.afternoon as f64 / tod_total) * 100.0,
                    loc(l, "Axş", "Eve", "Веч", "Akş"),
                    (tod.evening as f64 / tod_total) * 100.0,
                    loc(l, "Gec", "Ngt", "Ноч", "Gec"),
                    (tod.night as f64 / tod_total) * 100.0,
                ),
                p.style_muted(),
            ),
            Span::styled(
                format!(
                    "{}:{:.0}%",
                    loc(l, "Həftəsonu", "Wknd", "Вых", "H.sonu"),
                    s.weekend_activity_pct
                ),
                p.style_muted(),
            ),
        ]),
        Line::from(vec![
            Span::styled(
                format!("{}: ", loc(l, "Cəmi", "Total", "Всего", "Toplam")),
                p.style_muted(),
            ),
            Span::styled(
                format!("{}  ", s.total_events),
                Style::default().fg(p.text_primary).add_modifier(Modifier::BOLD),
            ),
            Span::styled(
                format!(
                    "{}:{} · {}:{} · {}:{} · {}:{} · {}:{} · UTC{:+}",
                    tr(l, Key::LblPosts),
                    s.by_category.posts,
                    loc(l, "Hekayələr", "Stories", "Истории", "Hikayeler"),
                    s.by_category.stories,
                    tr(l, Key::TabReposts),
                    s.by_category.reposts,
                    loc(l, "Rəylər", "Comments", "Коммент.", "Yorumlar"),
                    s.by_category.comments,
                    loc(l, "Dəyişikliklər", "Changes", "Изменения", "Değişiklikler"),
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
            " {} · [[/]] {} · [f] {} · [v] {} ",
            mode_lbl,
            loc(l, "Aralıq", "Range", "Период", "Aralık"),
            loc(l, "Kateqoriya", "Category", "Категория", "Kategori"),
            loc(l, "Görünüş", "View", "Вид", "Görünüm"),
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

        let date_hdr = format!("{:<12}", loc(l, "Tarix", "Date", "Дата", "Tarih"));
        let mut header_spans = vec![Span::styled(date_hdr, p.style_muted())];
        for d_idx in 0..7 {
            header_spans.push(Span::styled(format!("{:<3} ", t_weekday(l, d_idx)), p.style_muted()));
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

        for day_idx in 0..7 {
            let day_name = t_weekday(l, day_idx);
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
        Span::styled(
            format!("{}: ", loc(l, "Şkala", "Scale", "Шкала", "Ölçek")),
            p.style_muted(),
        ),
        Span::styled(format!("{} 0  ", glyph_for_level(0, unicode)), style_for_level(0, p)),
        Span::styled(
            format!("{} {}  ", glyph_for_level(1, unicode), loc(l, "az", "low", "низк.", "düşük")),
            style_for_level(1, p),
        ),
        Span::styled(
            format!("{} {}  ", glyph_for_level(2, unicode), loc(l, "orta", "med", "сред.", "orta")),
            style_for_level(2, p),
        ),
        Span::styled(
            format!("{} {}  ", glyph_for_level(3, unicode), loc(l, "yüksək", "high", "выс.", "yüksek")),
            style_for_level(3, p),
        ),
        Span::styled(
            format!(
                "{} {} ({} {})",
                glyph_for_level(4, unicode),
                loc(l, "pik", "peak", "пик", "zirve"),
                loc(l, "maks.", "max", "макс.", "maks."),
                hm.max_cell
            ),
            style_for_level(4, p),
        ),
    ]));

    f.render_widget(Paragraph::new(lines).block(grid_block), chunks[1]);
}
