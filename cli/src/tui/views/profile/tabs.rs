use std::collections::HashSet;

use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, ListState, Paragraph};
use ratatui::Frame;

use crate::api::dto::Target;
use crate::i18n::{t_on_off, tr, Key};
use crate::output::table::truncate_display;
use crate::output::{format_bytes, format_relative_time};
use crate::tui::app::App;
use crate::tui::widgets::progress_spans;

pub(super) fn render_media(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;
    let filtered = app.filtered_detail_media();
    let filter_lbl = match app.detail_media_filter {
        1 => tr(l, Key::LblPosts),
        2 => "Reels",
        3 => "Stories",
        4 => "Highlights",
        5 => tr(l, Key::LblVanished),
        _ => tr(l, Key::All),
    };
    let search_part = if app.detail_media_search.is_empty() {
        String::new()
    } else {
        format!(" · /\"{}\"", app.detail_media_search)
    };
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(p.style_border(true))
        .title(format!(
            " {} ({}/{}) · [f] {}{} ",
            tr(l, Key::TabMedia),
            filtered.len(),
            app.detail_media.len(),
            filter_lbl,
            search_part
        ));

    if filtered.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::EmptyMedia)))
                .style(p.style_muted())
                .block(block),
            area,
        );
        return;
    }

    let cap_w = area.width.saturating_sub(48) as usize;
    let items: Vec<ListItem> = filtered
        .iter()
        .map(|m| {
            let vanish = if m.is_vanished { " [VANISHED]" } else { "" };
            let cap = m
                .caption
                .as_deref()
                .or(m.highlight_title.as_deref())
                .unwrap_or("")
                .replace('\n', " ");
            ListItem::new(Line::from(vec![
                Span::styled(format!(" {:<10} ", truncate_display(&m.media_type, 10)), p.style_accent()),
                Span::styled(format!("{:<13} ", truncate_display(&m.id, 13)), Style::default().fg(p.text_primary)),
                Span::styled(format!("{:>8} ", format_bytes(m.file_size_bytes.max(0) as u64)), p.style_muted()),
                Span::styled(
                    truncate_display(&cap, cap_w),
                    Style::default().fg(p.text_primary),
                ),
                Span::styled(vanish, Style::default().fg(p.danger).add_modifier(Modifier::BOLD)),
            ]))
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.detail_media_sel.min(items.len() - 1)));
    f.render_stateful_widget(
        List::new(items).block(block).highlight_style(p.style_selected()),
        area,
        &mut state,
    );
}

pub(super) fn render_avatars(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(p.style_border(true))
        .title(format!(" {} ({}) · [Enter] View ", tr(l, Key::TabAvatars), app.detail_avatars.len()));

    if app.detail_avatars.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::LblNoAvatars)))
                .style(p.style_muted())
                .block(block),
            area,
        );
        return;
    }

    let items: Vec<ListItem> = app
        .detail_avatars
        .iter()
        .enumerate()
        .map(|(idx, av)| {
            let fname = av.rsplit('/').next().unwrap_or(av);
            ListItem::new(Line::from(vec![
                Span::styled(format!(" {:>2}. ", idx + 1), p.style_muted()),
                Span::styled(fname.to_string(), Style::default().fg(p.text_primary)),
            ]))
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.detail_avatars_sel.min(items.len() - 1)));
    f.render_stateful_widget(
        List::new(items).block(block).highlight_style(p.style_selected()),
        area,
        &mut state,
    );
}

pub(super) fn render_followers(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;

    let kind_lbl = match app.detail_rels_kind {
        0 => format!("{} ({})", tr(l, Key::LblFollowers), app.detail_rels.followers.len()),
        1 => format!("{} ({})", tr(l, Key::LblFollowing), app.detail_rels.following.len()),
        _ => format!("{} ({})", tr(l, Key::LblAudits), app.detail_rels.audits.len()),
    };
    let search_part = if app.detail_rels_search.is_empty() {
        String::new()
    } else {
        format!(" · /\"{}\"", app.detail_rels_search)
    };
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(p.style_border(true))
        .title(format!(" {} · [f] Switch{} ", kind_lbl, search_part));

    let items: Vec<ListItem> = match app.detail_rels_kind {
        0 => {
            let list = app.filtered_detail_followers();
            if list.is_empty() {
                f.render_widget(
                    Paragraph::new(format!("\n  {}", tr(l, Key::LblNoFollowers)))
                        .style(p.style_muted())
                        .block(block),
                    area,
                );
                return;
            }
            list.into_iter()
                .map(|u| {
                    let priv_tag = if u.is_private { " [PRIV]" } else { "" };
                    ListItem::new(Line::from(vec![
                        Span::styled(format!(" @{:<22} ", truncate_display(&u.username, 22)), p.style_accent()),
                        Span::styled(truncate_display(&u.full_name, 30), Style::default().fg(p.text_primary)),
                        Span::styled(priv_tag, p.style_muted()),
                    ]))
                })
                .collect()
        }
        1 => {
            let list = app.filtered_detail_following();
            if list.is_empty() {
                f.render_widget(
                    Paragraph::new(format!("\n  {}", tr(l, Key::LblNoFollowing)))
                        .style(p.style_muted())
                        .block(block),
                    area,
                );
                return;
            }
            list.into_iter()
                .map(|u| {
                    let priv_tag = if u.is_private { " [PRIV]" } else { "" };
                    ListItem::new(Line::from(vec![
                        Span::styled(format!(" @{:<22} ", truncate_display(&u.username, 22)), p.style_accent()),
                        Span::styled(truncate_display(&u.full_name, 30), Style::default().fg(p.text_primary)),
                        Span::styled(priv_tag, p.style_muted()),
                    ]))
                })
                .collect()
        }
        _ => {
            let list = app.filtered_detail_audits();
            if list.is_empty() {
                f.render_widget(
                    Paragraph::new(format!("\n  {}", tr(l, Key::LblNoAudits)))
                        .style(p.style_muted())
                        .block(block),
                    area,
                );
                return;
            }
            list.into_iter()
                .map(|a| {
                    let color = if a.event_type.contains("unfollow") || a.event_type.contains("lost") {
                        p.danger
                    } else {
                        p.success
                    };
                    ListItem::new(Line::from(vec![
                        Span::styled(
                            format!(" {:<16} ", truncate_display(&a.event_type, 16)),
                            Style::default().fg(color).add_modifier(Modifier::BOLD),
                        ),
                        Span::styled(format!("@{:<20} ", truncate_display(&a.username, 20)), p.style_accent()),
                        Span::styled(format_relative_time(Some(&a.timestamp)), p.style_muted()),
                    ]))
                })
                .collect()
        }
    };

    let mut state = ListState::default();
    state.select(Some(app.detail_rels_sel.min(items.len() - 1)));
    f.render_stateful_widget(
        List::new(items).block(block).highlight_style(p.style_selected()),
        area,
        &mut state,
    );
}

pub(super) fn render_comments(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;
    let batch = &app.detail_batch_comments;
    let show_batch = batch.running || batch.processed_posts > 0 || batch.last_error.is_some();

    let (batch_area, list_area) = if show_batch {
        let chunks = Layout::default()
            .direction(Direction::Vertical)
            .constraints([Constraint::Length(3), Constraint::Min(5)])
            .split(area);
        (Some(chunks[0]), chunks[1])
    } else {
        (None, area)
    };

    if let Some(ba) = batch_area {
        let pct = if batch.total_posts > 0 {
            ((batch.processed_posts.min(batch.total_posts) * 100) / batch.total_posts) as u8
        } else {
            0
        };
        let mut spans = vec![Span::styled(
            if batch.running { " Batch Sync: " } else { " Last Batch: " },
            p.style_accent(),
        )];
        spans.extend(progress_spans(p, pct, 18, batch.running && batch.total_posts == 0, app.tick_count));
        spans.push(Span::styled(
            format!(
                " {}/{} posts · {} comments",
                batch.processed_posts, batch.total_posts, batch.total_comments_collected
            ),
            Style::default().fg(p.text_primary),
        ));
        if let Some(ref sc) = batch.current_shortcode {
            if batch.running && !sc.is_empty() {
                spans.push(Span::styled(format!(" · /p/{}", sc), p.style_muted()));
            }
        }
        if let Some(ref err) = batch.last_error {
            if !err.trim().is_empty() {
                spans.push(Span::styled(
                    format!(" · {}", truncate_display(err, 36)),
                    Style::default().fg(p.danger),
                ));
            }
        }
        f.render_widget(
            Paragraph::new(Line::from(spans)).block(
                Block::default()
                    .borders(Borders::ALL)
                    .border_style(p.style_border(false)),
            ),
            ba,
        );
    }

    let filtered = app.filtered_detail_comments();
    let filter_lbl = match app.detail_comments_filter {
        1 => tr(l, Key::LblDeleted),
        2 => tr(l, Key::LblReplies),
        3 => tr(l, Key::LblTracked),
        _ => tr(l, Key::All),
    };
    let post_lbl = app
        .detail_comments_post_filter
        .as_deref()
        .map(|sc| format!("/p/{}", sc))
        .unwrap_or_else(|| tr(l, Key::LblAllPosts).to_string());
    let search_part = if app.detail_comments_search.is_empty() {
        String::new()
    } else {
        format!(" · /\"{}\"", app.detail_comments_search)
    };

    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(p.style_border(true))
        .title(format!(
            " {} ({}/{}) · [p] {} · [f] {}{} ",
            tr(l, Key::TabComments),
            filtered.len(),
            app.detail_comments.len(),
            post_lbl,
            filter_lbl,
            search_part
        ));

    if filtered.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::EmptyComments)))
                .style(p.style_muted())
                .block(block),
            list_area,
        );
        return;
    }

    let tracked_set: HashSet<String> = app
        .trackers
        .iter()
        .filter(|t| t.enabled)
        .map(|t| t.tracked_username.trim().trim_start_matches('@').to_ascii_lowercase())
        .collect();

    let text_w = list_area.width.saturating_sub(42) as usize;
    let items: Vec<ListItem> = filtered
        .iter()
        .map(|c| {
            let is_tracked = tracked_set.contains(
                &c.author_username
                    .trim()
                    .trim_start_matches('@')
                    .to_ascii_lowercase(),
            );
            let reply_pfx = if c.parent_comment_id.is_some() { "  ↳ " } else { " " };
            let author_style = if is_tracked {
                Style::default().fg(p.warning).add_modifier(Modifier::BOLD)
            } else {
                p.style_accent()
            };
            let mut spans = vec![
                Span::styled(reply_pfx, p.style_muted()),
                Span::styled(format!("@{} ", truncate_display(&c.author_username, 18)), author_style),
            ];
            if c.is_deleted {
                spans.push(Span::styled(
                    "[DELETED] ",
                    Style::default().fg(p.danger).add_modifier(Modifier::BOLD),
                ));
            }
            if is_tracked {
                spans.push(Span::styled("[TRACKED] ", Style::default().fg(p.warning)));
            }
            if let Some(ref mt) = c.media_type {
                if !mt.is_empty() {
                    spans.push(Span::styled(format!("[{}] ", mt), Style::default().fg(p.success)));
                }
            }
            spans.push(Span::styled(
                truncate_display(&c.text.replace('\n', " "), text_w),
                Style::default().fg(p.text_primary),
            ));
            spans.push(Span::styled(
                format!("  ♥{} · /p/{}", c.like_count, truncate_display(&c.post_id, 11)),
                p.style_muted(),
            ));
            ListItem::new(Line::from(spans))
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.detail_comments_sel.min(items.len() - 1)));
    f.render_stateful_widget(
        List::new(items).block(block).highlight_style(p.style_selected()),
        list_area,
        &mut state,
    );
}

pub(super) fn render_reposts(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(p.style_border(true))
        .title(format!(" {} ({}) · [Enter/o] Open ", tr(l, Key::TabReposts), app.detail_reposts.len()));

    if app.detail_reposts.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::EmptyReposts)))
                .style(p.style_muted())
                .block(block),
            area,
        );
        return;
    }

    let cap_w = area.width.saturating_sub(48) as usize;
    let items: Vec<ListItem> = app
        .detail_reposts
        .iter()
        .map(|r| {
            let src_tag = if r.quick_source.is_empty() {
                "remote"
            } else {
                &r.quick_source
            };
            let vanish = if r.is_vanished { " [VANISHED]" } else { "" };
            ListItem::new(Line::from(vec![
                Span::styled(format!(" @{:<18} ", truncate_display(&r.original_author_username, 18)), p.style_accent()),
                Span::styled(format!("/p/{:<12} ", truncate_display(&r.original_shortcode, 12)), Style::default().fg(p.text_primary)),
                Span::styled(format!("[{}] ", src_tag), p.style_muted()),
                Span::styled(
                    truncate_display(&r.caption.replace('\n', " "), cap_w),
                    Style::default().fg(p.text_primary),
                ),
                Span::styled(vanish, Style::default().fg(p.danger)),
            ]))
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.detail_reposts_sel.min(items.len() - 1)));
    f.render_stateful_widget(
        List::new(items).block(block).highlight_style(p.style_selected()),
        area,
        &mut state,
    );
}

pub(super) fn render_timeline(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(p.style_border(true))
        .title(format!(" {} ({}) · [Enter] Diff ", tr(l, Key::TabTimeline), app.detail_logs.len()));

    if app.detail_logs.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::LblNoTimeline)))
                .style(p.style_muted())
                .block(block),
            area,
        );
        return;
    }

    let val_w = area.width.saturating_sub(38) as usize;
    let items: Vec<ListItem> = app
        .detail_logs
        .iter()
        .map(|entry| {
            let summary = if entry.old_value.is_empty() {
                entry.new_value.replace('\n', " ")
            } else {
                format!(
                    "{} -> {}",
                    entry.old_value.replace('\n', " "),
                    entry.new_value.replace('\n', " ")
                )
            };
            ListItem::new(Line::from(vec![
                Span::styled(format!(" {:<18} ", truncate_display(&entry.event_type, 18)), p.style_accent()),
                Span::styled(truncate_display(&summary, val_w), Style::default().fg(p.text_primary)),
                Span::styled(format!("  {}", format_relative_time(Some(&entry.timestamp))), p.style_muted()),
            ]))
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.detail_logs_sel.min(items.len() - 1)));
    f.render_stateful_widget(
        List::new(items).block(block).highlight_style(p.style_selected()),
        area,
        &mut state,
    );
}

pub(super) fn render_policies(f: &mut Frame, area: Rect, app: &App, target: &Target) {
    let l = app.lang;
    let p = &app.palette;

    let rows: [(&str, String); 6] = [
        (tr(l, Key::Status), target.status.to_uppercase()),
        (tr(l, Key::Turbo), t_on_off(l, target.turbo_mode).into()),
        (tr(l, Key::LblInterval), format!("{} s", target.check_interval_seconds)),
        (tr(l, Key::LblSessionPolicy), target.session_policy.clone()),
        (tr(l, Key::LblGatewayPolicy), target.api_gateway_policy.clone()),
        (
            tr(l, Key::LblPoolOverride),
            format!(
                "{} (thr:{} pct:{:.1}%)",
                app.detail_pool.override_mode,
                app.detail_pool.custom_threshold,
                app.detail_pool.custom_percent
            ),
        ),
    ];

    let items: Vec<ListItem> = rows
        .iter()
        .map(|(label, val)| {
            ListItem::new(Line::from(vec![
                Span::styled(format!(" {:<28}", truncate_display(label, 27)), p.style_muted()),
                Span::styled(val.clone(), Style::default().fg(p.text_primary)),
            ]))
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.detail_policy_sel.min(items.len() - 1)));
    f.render_stateful_widget(
        List::new(items)
            .block(
                Block::default()
                    .borders(Borders::ALL)
                    .border_style(p.style_border(true))
                    .title(format!(" {} · [Enter/Space] Edit · [f] Flush Pool ", tr(l, Key::TabPolicies))),
            )
            .highlight_style(p.style_selected()),
        area,
        &mut state,
    );
}
