use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, ListState, Paragraph};
use ratatui::Frame;

use crate::i18n::{tr, Key};
use crate::output::format_relative_time;
use crate::output::table::truncate_display;
use crate::tui::app::App;
use crate::tui::layout::Breakpoint;

use super::yn;

pub(super) fn render_alerts(f: &mut Frame, area: Rect, app: &App, _bp: Breakpoint) {
    let l = app.lang;
    if app.notif_rules_mode {
        let block = Block::default()
            .borders(Borders::ALL)
            .border_style(app.palette.style_border(true))
            .title(format!(
                " {} · [g] {} · [Space] +/- · [p/b/v/m/s/f] · [h] Quiet ",
                tr(l, Key::AlertsRulesTitle),
                tr(l, Key::Back)
            ));
        let inner = block.inner(area);
        f.render_widget(block, area);
        let items: Vec<ListItem> = app
            .notif_rules
            .iter()
            .map(|r| {
                let scope = if r.scope_key == "global" {
                    tr(l, Key::AlertsGlobalDefault).to_string()
                } else {
                    app.targets
                        .iter()
                        .find(|t| t.id == r.scope_key)
                        .map(|t| format!("@{}", t.username))
                        .unwrap_or_else(|| r.scope_key.clone())
                };
                let on = if r.enabled { "[ON] " } else { "[OFF]" };
                let quiet = match (&r.quiet_start, &r.quiet_end) {
                    (Some(a), Some(b)) if !a.is_empty() && !b.is_empty() => format!(" {}-{}", a, b),
                    _ => String::new(),
                };
                let flags = format!(
                    "Priv:{} Bio:{} Av:{} Post:{} Story:{} Flw:{}",
                    yn(r.privacy_change),
                    yn(r.bio_change),
                    yn(r.avatar_change),
                    yn(r.post_count_change),
                    yn(r.story_added),
                    yn(r.followers_change),
                );
                ListItem::new(vec![
                    Line::from(vec![
                        Span::styled(
                            on,
                            if r.enabled {
                                Style::default().fg(app.palette.success)
                            } else {
                                app.palette.style_muted()
                            },
                        ),
                        Span::raw(" "),
                        Span::styled(
                            scope,
                            Style::default()
                                .fg(app.palette.text_primary)
                                .add_modifier(Modifier::BOLD),
                        ),
                        Span::styled(quiet, app.palette.style_muted()),
                    ]),
                    Line::from(Span::styled(format!("      {}", flags), app.palette.style_muted())),
                ])
            })
            .collect();
        let mut st = ListState::default();
        st.select(Some(app.rules_selected.min(items.len().saturating_sub(1))));
        f.render_stateful_widget(
            List::new(items).highlight_style(app.palette.style_selected()),
            inner,
            &mut st,
        );
        return;
    }

    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(
            " {} · {}: {} {} · [Enter] Open · [g] {} ",
            tr(l, Key::NavAlerts),
            tr(l, Key::HdrUnread),
            app.notifications.unread_count,
            if app.notif_unread_only {
                tr(l, Key::AlertsUnreadOnly)
            } else {
                ""
            },
            tr(l, Key::AlertsRulesTitle)
        ));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let list = app.filtered_notifications();
    if list.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::EmptyNotifications)))
                .style(app.palette.style_muted()),
            inner,
        );
        return;
    }
    let w = inner.width.saturating_sub(2) as usize;
    let items: Vec<ListItem> = list
        .iter()
        .map(|n| {
            let dot = if n.is_read { "  " } else { "● " };
            let dot_style = if n.is_read {
                app.palette.style_muted()
            } else {
                Style::default().fg(app.palette.accent)
            };
            let badge = notification_media_badge(n, &app.palette);
            let badge_w = badge.as_ref().map(|(s, _)| s.chars().count() + 1).unwrap_or(0);
            let mut title_spans = vec![Span::styled(dot, dot_style)];
            if let Some((lbl, style)) = badge {
                title_spans.push(Span::styled(lbl, style));
                title_spans.push(Span::raw(" "));
            }
            title_spans.push(Span::styled(
                truncate_display(&n.title, w.saturating_sub(10 + badge_w)),
                Style::default().fg(app.palette.text_primary),
            ));
            title_spans.push(Span::raw(" "));
            title_spans.push(Span::styled(
                format_relative_time(Some(&n.timestamp)),
                app.palette.style_muted(),
            ));
            let body_prefix = match n.ref_id.as_deref() {
                Some(r) if !r.trim().is_empty() => format!("  [{}] {}", r.trim(), n.body),
                _ => format!("  {}", n.body),
            };
            ListItem::new(vec![
                Line::from(title_spans),
                Line::from(Span::styled(
                    truncate_display(&body_prefix, w),
                    app.palette.style_muted(),
                )),
            ])
        })
        .collect();
    let mut st = ListState::default();
    st.select(Some(app.notif_selected.min(items.len().saturating_sub(1))));
    f.render_stateful_widget(
        List::new(items).highlight_style(app.palette.style_selected()),
        inner,
        &mut st,
    );
}

fn notification_media_badge(
    n: &crate::api::dto::NotificationRecord,
    p: &crate::theme::Palette,
) -> Option<(&'static str, Style)> {
    let mt = n.media_type.as_deref().unwrap_or("").to_ascii_lowercase();
    let et = n.event_type.to_ascii_lowercase();
    let has_thumb = n
        .media_thumbnail
        .as_deref()
        .is_some_and(|s| !s.trim().is_empty());
    let uni = p.unicode;
    if mt == "video" || mt == "reel" {
        Some((
            if uni { "[▶ Video]" } else { "[VIDEO]" },
            Style::default().fg(p.accent).add_modifier(Modifier::BOLD),
        ))
    } else if et.starts_with("story") || mt == "story" {
        Some((
            if uni { "[◉ Story]" } else { "[STORY]" },
            Style::default().fg(p.warning).add_modifier(Modifier::BOLD),
        ))
    } else if et.starts_with("highlight") || mt == "highlight" {
        Some((
            if uni { "[★ Highlight]" } else { "[HL]" },
            Style::default().fg(p.warning),
        ))
    } else if et.starts_with("repost") || mt == "repost" {
        Some((
            if uni { "[↻ Repost]" } else { "[REPOST]" },
            Style::default().fg(p.success),
        ))
    } else if et == "avatar_change" || mt == "avatar" {
        Some((
            if uni { "[◎ Avatar]" } else { "[AVATAR]" },
            Style::default().fg(p.accent),
        ))
    } else if et.starts_with("post") || has_thumb {
        Some((
            if uni { "[▣ Post]" } else { "[POST]" },
            Style::default().fg(p.accent),
        ))
    } else {
        None
    }
}

pub(super) fn render_trackers(f: &mut Frame, area: Rect, app: &App, _bp: Breakpoint) {
    let l = app.lang;
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(" {} ({}) ", tr(l, Key::NavTrackers), app.trackers.len()));
    let inner = block.inner(area);
    f.render_widget(block, area);

    if app.trackers.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::EmptyTrackers)))
                .style(app.palette.style_muted()),
            inner,
        );
        return;
    }
    let items: Vec<ListItem> = app
        .trackers
        .iter()
        .map(|tr_item| {
            let badge = if tr_item.enabled { "●" } else { "⏸" };
            let col = if tr_item.enabled {
                app.palette.success
            } else {
                app.palette.warning
            };
            ListItem::new(Line::from(vec![
                Span::styled(format!("{} ", badge), Style::default().fg(col)),
                Span::styled(
                    format!("@{:<18}", tr_item.tracked_username),
                    Style::default()
                        .fg(app.palette.text_primary)
                        .add_modifier(Modifier::BOLD),
                ),
                Span::styled(tr_item.note.clone(), app.palette.style_muted()),
            ]))
        })
        .collect();
    let mut st = ListState::default();
    st.select(Some(app.trackers_selected.min(items.len().saturating_sub(1))));
    f.render_stateful_widget(
        List::new(items).highlight_style(app.palette.style_selected()),
        inner,
        &mut st,
    );
}
