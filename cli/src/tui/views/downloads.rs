use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, ListState, Paragraph};
use ratatui::Frame;

use crate::i18n::{t_download_status, tr, Key};
use crate::output::table::truncate_display;
use crate::output::{format_bytes, format_speed};
use crate::tui::app::{App, DownloadFilter};
use crate::tui::layout::Breakpoint;
use crate::tui::widgets::progress_spans;

pub(super) fn render_downloads(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let l = app.lang;
    let s = &app.downloads.summary;
    let paused_banner = if s.paused_all {
        format!(" · {}", tr(l, Key::Paused).to_uppercase())
    } else {
        String::new()
    };
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(" {}{} ", tr(l, Key::NavDownloads), paused_banner));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(2), Constraint::Min(4)])
        .split(inner);

    let filter_spans: Vec<Span> = DownloadFilter::ALL
        .iter()
        .map(|&flt| {
            Span::styled(
                format!("[{}] ", flt.label(l)),
                if flt == app.download_filter {
                    app.palette.style_accent()
                } else {
                    app.palette.style_muted()
                },
            )
        })
        .collect();

    let summary_line = Line::from(vec![
        Span::styled(
            format!("{}: {} ", tr(l, Key::Active), s.active),
            Style::default()
                .fg(app.palette.accent)
                .add_modifier(Modifier::BOLD),
        ),
        Span::styled(format!("· {}: {} ", tr(l, Key::Queued), s.queued), app.palette.style_muted()),
        Span::styled(
            format!("· {}: {} ", tr(l, Key::Completed), s.completed),
            Style::default().fg(app.palette.success),
        ),
        Span::styled(
            format!("· {}: {} ", tr(l, Key::Failed), s.failed),
            if s.failed > 0 {
                Style::default().fg(app.palette.danger)
            } else {
                app.palette.style_muted()
            },
        ),
        Span::styled(
            format!("· {} · {}: {}", format_speed(s.total_speed_bps), tr(l, Key::Workers), s.workers),
            app.palette.style_muted(),
        ),
    ]);
    f.render_widget(Paragraph::new(vec![summary_line, Line::from(filter_spans)]), chunks[0]);

    let items = app.filtered_downloads();
    if items.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::EmptyDownloads)))
                .style(app.palette.style_muted()),
            chunks[1],
        );
        return;
    }

    let w = chunks[1].width.saturating_sub(2) as usize;
    let bar_w = if bp == Breakpoint::Compact { 14 } else { 20 };

    let list_items: Vec<ListItem> = items
        .iter()
        .map(|d| {
            let (glyph, color) = match d.status.as_str() {
                "downloading" => ("▶", app.palette.accent),
                "completed" => ("✓", app.palette.success),
                "queued" => ("◷", app.palette.text_muted),
                "paused" => ("⏸", app.palette.warning),
                _ => ("✕", app.palette.danger),
            };
            let title_line = Line::from(vec![
                Span::styled(format!("{} ", glyph), Style::default().fg(color)),
                Span::styled(
                    truncate_display(&format!("@{} · {} [{}]", d.username, d.shortcode, d.media_type), w.saturating_sub(3)),
                    Style::default().fg(app.palette.text_primary),
                ),
            ]);

            let detail_line = match d.status.as_str() {
                "downloading" => {
                    let indeterminate = d.progress < 100 && d.speed_bps == 0;
                    let mut spans = vec![Span::raw("  ")];
                    spans.extend(progress_spans(
                        &app.palette,
                        d.progress,
                        bar_w,
                        indeterminate,
                        app.tick_count,
                    ));
                    spans.push(Span::styled(
                        format!(
                            " {:>3}%  {}",
                            d.progress,
                            if d.speed_bps > 0 {
                                format_speed(d.speed_bps)
                            } else {
                                "...".to_string()
                            }
                        ),
                        app.palette.style_muted(),
                    ));
                    Line::from(spans)
                }
                "completed" => Line::from(Span::styled(
                    format!("  {} · {}", tr(l, Key::Completed), format_bytes(d.file_size_bytes.max(0) as u64)),
                    Style::default().fg(app.palette.success),
                )),
                "failed" => Line::from(Span::styled(
                    truncate_display(
                        &format!("  {} · {}", tr(l, Key::Failed), d.error.as_deref().unwrap_or("[r]")),
                        w,
                    ),
                    Style::default().fg(app.palette.danger),
                )),
                _ => Line::from(Span::styled(
                    format!("  {}", t_download_status(l, &d.status)),
                    app.palette.style_muted(),
                )),
            };

            ListItem::new(vec![title_line, detail_line])
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.downloads_selected.min(list_items.len().saturating_sub(1))));
    f.render_stateful_widget(
        List::new(list_items).highlight_style(app.palette.style_selected()),
        chunks[1],
        &mut state,
    );
}
