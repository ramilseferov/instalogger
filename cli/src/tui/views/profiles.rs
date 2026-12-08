use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, ListState, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{tr, Key};
use crate::output::table::truncate_display;
use crate::output::{format_count, format_relative_time};
use crate::tui::app::App;
use crate::tui::layout::Breakpoint;

pub(super) fn render_profiles(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let l = app.lang;
    let filter_labels = [
        tr(l, Key::All),
        tr(l, Key::Active),
        tr(l, Key::Paused),
        tr(l, Key::Turbo),
        tr(l, Key::Private),
        tr(l, Key::Failed),
    ];
    let title = format!(
        " {} · {}: {} {} ",
        tr(l, Key::NavProfiles),
        tr(l, Key::Filter),
        filter_labels[app.targets_status_filter.min(5)],
        if app.targets_filter.is_empty() {
            String::new()
        } else {
            format!("· /{}", app.targets_filter)
        }
    );
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(title);
    let inner = block.inner(area);
    f.render_widget(block, area);

    let list = app.filtered_targets();
    if list.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::EmptyProfiles)))
                .style(app.palette.style_muted())
                .wrap(Wrap { trim: true }),
            inner,
        );
        return;
    }

    let w = inner.width.saturating_sub(2) as usize;
    let items: Vec<ListItem> = list
        .iter()
        .map(|t| {
            let syncing = app.archiving_ids.contains(&t.id);
            let (st_glyph, st_color) = if syncing {
                ("↓", app.palette.accent)
            } else if t.status == "paused" {
                ("⏸", app.palette.warning)
            } else if t.status == "error" {
                ("!", app.palette.danger)
            } else {
                ("●", app.palette.success)
            };
            let turbo_tag = if t.turbo_mode { " TURBO" } else { "" };
            let priv_tag = if t.is_private {
                format!(" [{}]", tr(l, Key::Private))
            } else {
                String::new()
            };

            if bp == Breakpoint::Compact {
                let l1 = Line::from(vec![
                    Span::styled(format!("{} ", st_glyph), Style::default().fg(st_color)),
                    Span::styled(
                        truncate_display(&format!("@{}{}", t.username, turbo_tag), w.saturating_sub(4)),
                        Style::default()
                            .fg(app.palette.text_primary)
                            .add_modifier(Modifier::BOLD),
                    ),
                ]);
                let l2 = Line::from(Span::styled(
                    truncate_display(
                        &format!(
                            "  {} {} · {} {} · {}{}",
                            format_count(t.followers_count),
                            tr(l, Key::LblFollowers),
                            format_count(t.media_count),
                            tr(l, Key::LblPosts),
                            format_relative_time(t.last_checked_at.as_deref()),
                            priv_tag
                        ),
                        w,
                    ),
                    app.palette.style_muted(),
                ));
                ListItem::new(vec![l1, l2])
            } else {
                let row = format!(
                    "{:<18} {:>8} · {:>5} · {:>4}s  {}{}{}",
                    truncate_display(&format!("@{}", t.username), 18),
                    format_count(t.followers_count),
                    format_count(t.media_count),
                    t.check_interval_seconds,
                    format_relative_time(t.last_checked_at.as_deref()),
                    turbo_tag,
                    priv_tag
                );
                ListItem::new(Line::from(vec![
                    Span::styled(format!("{} ", st_glyph), Style::default().fg(st_color)),
                    Span::raw(truncate_display(&row, w.saturating_sub(2))),
                ]))
            }
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.targets_selected.min(items.len().saturating_sub(1))));
    f.render_stateful_widget(
        List::new(items).highlight_style(app.palette.style_selected()),
        inner,
        &mut state,
    );
}
