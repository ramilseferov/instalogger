use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, ListState, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{tr, Key};
use crate::output::table::truncate_display;
use crate::output::{format_bytes, format_count, format_relative_time, format_speed, human_provider_name};
use crate::tui::app::*;
use crate::tui::layout::Breakpoint;
use crate::tui::widgets::{progress_spans, segmented_bar_spans};

use super::{on_off, scope_pill, yn};

pub(super) fn render_profiles(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let filter_labels = ["All", "Active", "Paused", "Turbo", "Private", "Error"];
    let title = format!(
        " {} · Filter: {} {} ",
        tr(app.lang, Key::NavProfiles),
        filter_labels[app.targets_status_filter],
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
            Paragraph::new(format!("\n  {}", tr(app.lang, Key::EmptyProfiles)))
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
            let priv_tag = if t.is_private { " [Private]" } else { "" };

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
                            "  {} flw · {} posts · {}{}",
                            format_count(t.followers_count),
                            format_count(t.media_count),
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
                    "{:<18} {:>8} flw  {:>5} posts  {:>4}s  {}{}{}",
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
    let widget = List::new(items).highlight_style(app.palette.style_selected());
    f.render_stateful_widget(widget, inner, &mut state);
}

pub(super) fn render_downloads(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let s = &app.downloads.summary;
    let paused_banner = if s.paused_all { " · ALL PAUSED" } else { "" };
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(" {}{} ", tr(app.lang, Key::NavDownloads), paused_banner));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(2), Constraint::Min(4)])
        .split(inner);

    // Live Summary + Filter Strip
    let mut filter_spans = Vec::new();
    for flt in DownloadFilter::ALL {
        let active = flt == app.download_filter;
        filter_spans.push(Span::styled(
            format!("[{}] ", flt.label()),
            if active {
                app.palette.style_accent()
            } else {
                app.palette.style_muted()
            },
        ));
    }
    let summary_line = Line::from(vec![
        Span::styled(
            format!("Active: {} ", s.active),
            Style::default().fg(app.palette.accent).add_modifier(Modifier::BOLD),
        ),
        Span::styled(format!("· Queued: {} ", s.queued), app.palette.style_muted()),
        Span::styled(format!("· Done: {} ", s.completed), Style::default().fg(app.palette.success)),
        Span::styled(
            format!("· Failed: {} ", s.failed),
            if s.failed > 0 {
                Style::default().fg(app.palette.danger)
            } else {
                app.palette.style_muted()
            },
        ),
        Span::styled(
            format!("· {} · Workers: {}", format_speed(s.total_speed_bps), s.workers),
            app.palette.style_muted(),
        ),
    ]);
    f.render_widget(Paragraph::new(vec![summary_line, Line::from(filter_spans)]), chunks[0]);

    let items = app.filtered_downloads();
    if items.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(app.lang, Key::EmptyDownloads)))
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
                                "working...".to_string()
                            }
                        ),
                        app.palette.style_muted(),
                    ));
                    Line::from(spans)
                }
                "completed" => Line::from(Span::styled(
                    format!(
                        "  {} · {}",
                        tr(app.lang, Key::Completed),
                        format_bytes(d.file_size_bytes.max(0) as u64)
                    ),
                    Style::default().fg(app.palette.success),
                )),
                "failed" => Line::from(Span::styled(
                    truncate_display(
                        &format!(
                            "  {} · {}",
                            tr(app.lang, Key::Failed),
                            d.error.as_deref().unwrap_or("retry with [r]")
                        ),
                        w,
                    ),
                    Style::default().fg(app.palette.danger),
                )),
                _ => Line::from(Span::styled(
                    format!("  {}", d.status),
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

pub(super) fn render_alerts(f: &mut Frame, area: Rect, app: &App, _bp: Breakpoint) {
    if app.notif_rules_mode {
        let block = Block::default()
            .borders(Borders::ALL)
            .border_style(app.palette.style_border(true))
            .title(" Notification Rules · [g] Feed · [Space] Enable · [p/b/v/m/s/f] Events · [h] Quiet ");
        let inner = block.inner(area);
        f.render_widget(block, area);
        let items: Vec<ListItem> = app
            .notif_rules
            .iter()
            .map(|r| {
                let scope = if r.scope_key == "global" {
                    "Global Default".to_string()
                } else {
                    app.targets
                        .iter()
                        .find(|t| t.id == r.scope_key)
                        .map(|t| format!("@{}", t.username))
                        .unwrap_or_else(|| r.scope_key.clone())
                };
                let on = if r.enabled { "[ON] " } else { "[OFF]" };
                let quiet = match (&r.quiet_start, &r.quiet_end) {
                    (Some(a), Some(b)) if !a.is_empty() && !b.is_empty() => format!(" Quiet {}-{}", a, b),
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
                        Span::styled(on, if r.enabled { Style::default().fg(app.palette.success) } else { app.palette.style_muted() }),
                        Span::raw(" "),
                        Span::styled(scope, Style::default().fg(app.palette.text_primary).add_modifier(Modifier::BOLD)),
                        Span::styled(quiet, app.palette.style_muted()),
                    ]),
                    Line::from(Span::styled(format!("      {}", flags), app.palette.style_muted())),
                ])
            })
            .collect();
        let mut st = ListState::default();
        st.select(Some(app.rules_selected.min(items.len().saturating_sub(1))));
        f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
        return;
    }

    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(
            " {} · {} unread {} · [g] Rules ",
            tr(app.lang, Key::NavAlerts),
            app.notifications.unread_count,
            if app.notif_unread_only { "(Unread only)" } else { "" }
        ));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let list = app.filtered_notifications();
    if list.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(app.lang, Key::EmptyNotifications)))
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
            ListItem::new(vec![
                Line::from(vec![
                    Span::styled(dot, dot_style),
                    Span::styled(
                        truncate_display(&n.title, w.saturating_sub(10)),
                        Style::default().fg(app.palette.text_primary),
                    ),
                    Span::raw(" "),
                    Span::styled(
                        format_relative_time(Some(&n.timestamp)),
                        app.palette.style_muted(),
                    ),
                ]),
                Line::from(Span::styled(
                    truncate_display(&format!("  {}", n.body), w),
                    app.palette.style_muted(),
                )),
            ])
        })
        .collect();
    let mut st = ListState::default();
    st.select(Some(app.notif_selected.min(items.len().saturating_sub(1))));
    f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
}


pub(super) fn render_trackers(f: &mut Frame, area: Rect, app: &App, _bp: Breakpoint) {
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(" {} ({}) ", tr(app.lang, Key::NavTrackers), app.trackers.len()));
    let inner = block.inner(area);
    f.render_widget(block, area);

    if app.trackers.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(app.lang, Key::EmptyTrackers)))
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
            let col = if tr_item.enabled { app.palette.success } else { app.palette.warning };
            ListItem::new(Line::from(vec![
                Span::styled(format!("{} ", badge), Style::default().fg(col)),
                Span::styled(
                    format!("@{:<18}", tr_item.tracked_username),
                    Style::default().fg(app.palette.text_primary).add_modifier(Modifier::BOLD),
                ),
                Span::styled(tr_item.note.clone(), app.palette.style_muted()),
            ]))
        })
        .collect();
    let mut st = ListState::default();
    st.select(Some(app.trackers_selected.min(items.len().saturating_sub(1))));
    f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
}

pub(super) fn render_gateway(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let gw = &app.gateway;
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(
            " {} · {} · Mode: {} ",
            tr(app.lang, Key::NavGateway),
            if gw.is_operational { tr(app.lang, Key::Ready) } else { tr(app.lang, Key::Off) },
            gw.mode
        ));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(5), Constraint::Min(4)])
        .split(inner);

    let pct = if gw.monthly_limit > 0 {
        ((gw.monthly_used as f64 / gw.monthly_limit as f64) * 100.0).min(100.0) as u8
    } else {
        0
    };
    let mut quota_line = vec![Span::styled(" Quota: ", app.palette.style_muted())];
    quota_line.extend(progress_spans(
        &app.palette,
        pct,
        if bp == Breakpoint::Compact { 12 } else { 22 },
        false,
        0,
    ));
    quota_line.push(Span::styled(
        format!(" {} / {} ({})", gw.monthly_used, gw.monthly_limit, gw.usage_month),
        app.palette.style_muted(),
    ));

    let scope_line = Line::from(vec![
        Span::styled(" Scopes: ", app.palette.style_muted()),
        scope_pill(&app.palette, "[S]Stories", gw.features.stories),
        Span::raw(" "),
        scope_pill(&app.palette, "[C]Comments", gw.features.comments),
        Span::raw(" "),
        scope_pill(&app.palette, "[P]Profiles", gw.features.profiles),
        Span::raw(" "),
        scope_pill(&app.palette, "[O]Posts", gw.features.posts),
        Span::raw(" "),
        scope_pill(&app.palette, "[A]Audience", gw.features.audience),
    ]);
    let endpoint_line = Line::from(vec![
        Span::styled(" Endpoint: ", app.palette.style_muted()),
        Span::styled(
            truncate_display(&gw.base_url, chunks[0].width.saturating_sub(14) as usize),
            Style::default().fg(app.palette.text_primary),
        ),
    ]);
    let test_line = if let Some(ref rep) = app.gateway_last_test {
        Line::from(Span::styled(
            format!(
                " Last Test: {} (HTTP {} · {} ms)",
                if rep.ok { "OK" } else { "Failed" },
                rep.http_code,
                rep.latency_ms
            ),
            Style::default().fg(if rep.ok { app.palette.success } else { app.palette.danger }),
        ))
    } else {
        Line::from(Span::styled(" Press [t] to test Cloud API connection", app.palette.style_muted()))
    };

    f.render_widget(
        Paragraph::new(vec![Line::from(quota_line), scope_line, endpoint_line, test_line]),
        chunks[0],
    );

    if gw.keys.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(app.lang, Key::EmptyGatewayKeys)))
                .style(app.palette.style_muted()),
            chunks[1],
        );
        return;
    }

    let items: Vec<ListItem> = gw
        .keys
        .iter()
        .map(|k| {
            let col = match k.status.as_str() {
                "active" => app.palette.success,
                "paused" => app.palette.warning,
                _ => app.palette.danger,
            };
            let k_pct = if k.monthly_limit > 0 {
                ((k.monthly_used as f64 / k.monthly_limit as f64) * 100.0).min(100.0) as u8
            } else {
                0
            };
            let mut l2 = vec![Span::raw("   ")];
            l2.extend(progress_spans(&app.palette, k_pct, 10, false, 0));
            l2.push(Span::styled(
                format!(" {}/{} · {} · {}ms", k.monthly_used, k.monthly_limit, k.status, k.last_latency_ms),
                app.palette.style_muted(),
            ));
            ListItem::new(vec![
                Line::from(vec![
                    Span::styled("● ", Style::default().fg(col)),
                    Span::styled(
                        format!("{} ", k.label),
                        Style::default().fg(app.palette.text_primary).add_modifier(Modifier::BOLD),
                    ),
                    Span::styled(format!("{} ({})", k.key_masked, k.plan), app.palette.style_muted()),
                ]),
                Line::from(l2),
            ])
        })
        .collect();

    let mut st = ListState::default();
    st.select(Some(app.gateway_selected.min(items.len().saturating_sub(1))));
    f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), chunks[1], &mut st);
}


pub(super) fn render_account(f: &mut Frame, area: Rect, app: &App) {
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(" {} ", tr(app.lang, Key::NavAccount)));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let sess_ok = app.settings.has_session_cookie;
    let pin_on = app.auth.enabled;
    let lines = vec![
        Line::from(""),
        Line::from(Span::styled("  Instagram Account Session", app.palette.style_accent())),
        Line::from(vec![
            Span::styled("    Status: ", app.palette.style_muted()),
            Span::styled(
                if sess_ok { tr(app.lang, Key::Connected) } else { tr(app.lang, Key::NotLinked) },
                Style::default().fg(if sess_ok { app.palette.success } else { app.palette.warning }),
            ),
        ]),
        Line::from(Span::styled("    [s] Link / Update Cookie (masked)   [x] Unlink Session", app.palette.style_muted())),
        Line::from(""),
        Line::from(Span::styled("  Dashboard PIN Lock", app.palette.style_accent())),
        Line::from(vec![
            Span::styled("    Status: ", app.palette.style_muted()),
            Span::styled(
                if pin_on {
                    format!("{} (auto-lock: {} min)", tr(app.lang, Key::Enabled), app.auth.timeout_minutes)
                } else {
                    tr(app.lang, Key::Disabled).to_string()
                },
                Style::default().fg(if pin_on { app.palette.success } else { app.palette.warning }),
            ),
        ]),
        Line::from(Span::styled(
            "    [p] Setup / Change PIN   [t] Set Timeout   [d] Disable PIN   [L] Lock Now",
            app.palette.style_muted(),
        )),
        Line::from(""),
        Line::from(Span::styled("  Archive Vault Protection", app.palette.style_accent())),
        Line::from(vec![
            Span::styled("    Vault:  ", app.palette.style_muted()),
            Span::styled(
                if app.auth.vault_isolated {
                    tr(app.lang, Key::VaultProtected)
                } else {
                    tr(app.lang, Key::VaultStandard)
                },
                Style::default().fg(app.palette.success),
            ),
        ]),
    ];
    f.render_widget(Paragraph::new(lines).wrap(Wrap { trim: false }), inner);
}

pub(super) fn render_storage(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let st = &app.storage;
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(
            " {} · {} ",
            tr(app.lang, Key::NavStorage),
            format_bytes(st.total_bytes)
        ));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(5), Constraint::Min(4)])
        .split(inner);

    let bar_w = chunks[0].width.saturating_sub(4) as usize;
    let segs = [
        (st.archives_bytes, app.palette.accent),
        (st.db_bytes, app.palette.success),
        (st.repost_cache_bytes + st.comment_cache_bytes, app.palette.warning),
        (st.logs_bytes + st.orphan_bytes, app.palette.danger),
    ];
    let mut bar_line = vec![Span::raw(" ")];
    bar_line.extend(segmented_bar_spans(&app.palette, &segs, st.total_bytes, bar_w));

    let legend = Line::from(vec![
        Span::styled(format!(" Archives: {} ", format_bytes(st.archives_bytes)), Style::default().fg(app.palette.accent)),
        Span::styled(format!("· DB: {} ", format_bytes(st.db_bytes)), Style::default().fg(app.palette.success)),
        Span::styled(format!("· Cache: {} ", format_bytes(st.repost_cache_bytes + st.comment_cache_bytes)), Style::default().fg(app.palette.warning)),
        Span::styled(format!("· Logs/Orphans: {}", format_bytes(st.logs_bytes + st.orphan_bytes)), Style::default().fg(app.palette.danger)),
    ]);
    let vault_line = Line::from(Span::styled(
        format!(
            " Vault: {} · [z] Export ZIP · [m] Clean Profile · [l] Logs · [c] Cache · [o] Orphans",
            if st.vault_isolated { tr(app.lang, Key::VaultProtected) } else { tr(app.lang, Key::VaultStandard) }
        ),
        app.palette.style_muted(),
    ));
    f.render_widget(
        Paragraph::new(vec![Line::from(bar_line), legend, vault_line]).wrap(Wrap { trim: false }),
        chunks[0],
    );

    let items: Vec<ListItem> = st
        .targets
        .iter()
        .map(|t| {
            let line = if bp == Breakpoint::Compact {
                format!(
                    "@{} · {} ({} files)",
                    t.username,
                    format_bytes(t.total_bytes),
                    t.file_count
                )
            } else {
                format!(
                    "@{:<18} {:>9}  Posts {:>8}  Reels {:>8}  Files {:>4}",
                    truncate_display(&t.username, 18),
                    format_bytes(t.total_bytes),
                    format_bytes(t.posts_bytes),
                    format_bytes(t.reels_bytes),
                    t.file_count
                )
            };
            ListItem::new(Line::from(Span::styled(line, Style::default().fg(app.palette.text_primary))))
        })
        .collect();
    let mut state = ListState::default();
    state.select(Some(app.storage_selected.min(items.len().saturating_sub(1))));
    f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), chunks[1], &mut state);
}

pub(super) fn render_backup(f: &mut Frame, area: Rect, app: &App) {
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(" {} · [Enter] Run ", tr(app.lang, Key::NavBackup)));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let options = [
        ("Export Full Backup (JSON)", "Profiles, settings, follower pools & notification rules"),
        ("Export Profiles Only (JSON)", "Portable profile list with policies"),
        ("Export Profiles Table (CSV)", "Spreadsheet-ready CSV export"),
        ("Restore Backup (Merge)", "Import JSON or CSV file, updating matching profiles"),
        ("Restore Backup (Skip Existing)", "Import only new profiles without overwriting"),
    ];
    let items: Vec<ListItem> = options
        .iter()
        .map(|(title, desc)| {
            ListItem::new(vec![
                Line::from(Span::styled(
                    format!("  {}", title),
                    Style::default().fg(app.palette.text_primary).add_modifier(Modifier::BOLD),
                )),
                Line::from(Span::styled(format!("    {}", desc), app.palette.style_muted())),
            ])
        })
        .collect();
    let mut st = ListState::default();
    st.select(Some(app.backup_cursor));
    f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
}

pub(super) fn render_system(f: &mut Frame, area: Rect, app: &App) {
    let tabs = format!(
        " {} {} {} · [←/→] Switch ",
        if app.system_tab == SystemTab::Settings { "[Settings]" } else { "Settings" },
        if app.system_tab == SystemTab::Logs { "[Live Logs]" } else { "Live Logs" },
        if app.system_tab == SystemTab::Daemon { "[Daemon & Engines]" } else { "Daemon & Engines" },
    );
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(tabs);
    let inner = block.inner(area);
    f.render_widget(block, area);

    match app.system_tab {
        SystemTab::Settings => {
            let s = &app.settings;
            let rows = [
                ("Speed Preset", s.archiver_speed_preset.clone()),
                ("Download Workers", s.download_workers.to_string()),
                ("Auto Download Media", on_off(s.auto_download_media).into()),
                ("Video Quality", s.yt_dlp_quality.clone()),
                ("Video Engine", on_off(s.yt_dlp_enabled).into()),
                ("Follower Batching Pool", s.pool_mode.clone()),
                ("Follower Anti-Flicker", on_off(s.pool_anti_flicker).into()),
                ("Reposts Tracking", on_off(s.reposts_enabled).into()),
                ("Cache Reposts On Open", on_off(s.reposts_cache_on_open).into()),
                ("Termux Alerts", on_off(s.enable_termux_api).into()),
                ("Telegram Bot Token", if s.telegram_bot_token.is_empty() { "Not set".into() } else { "Configured".into() }),
                ("Telegram Chat ID", if s.telegram_chat_id.is_empty() { "Not set".into() } else { s.telegram_chat_id.clone() }),
                ("Language", app.lang.code().to_uppercase()),
                ("Terminal Theme", app.cfg.theme.as_str().to_string()),
            ];
            let items: Vec<ListItem> = rows
                .iter()
                .map(|(k, v)| {
                    ListItem::new(Line::from(vec![
                        Span::styled(format!("  {:<24} ", k), app.palette.style_muted()),
                        Span::styled(v.clone(), Style::default().fg(app.palette.text_primary).add_modifier(Modifier::BOLD)),
                    ]))
                })
                .collect();
            let mut st = ListState::default();
            st.select(Some(app.settings_selected.min(items.len().saturating_sub(1))));
            f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
        }
        SystemTab::Logs => {
            let log_chunks = Layout::default()
                .direction(Direction::Vertical)
                .constraints([Constraint::Length(1), Constraint::Min(3)])
                .split(inner);

            let lvl_lbl = app.logs_level.as_deref().unwrap_or("ALL");
            let search_lbl = if app.logs_search.trim().is_empty() {
                String::new()
            } else {
                format!(" · Search: \"{}\"", truncate_display(&app.logs_search, 16))
            };
            let bar = format!(
                "  Level: [{}]{} · Follow: {} · ({} entries)  [/] Search  [l] Level  [f] Follow  [e] Export  [Enter] Inspect",
                lvl_lbl,
                search_lbl,
                if app.logs_follow { "ON" } else { "OFF" },
                app.logs.len()
            );
            f.render_widget(
                Paragraph::new(Span::styled(
                    truncate_display(&bar, log_chunks[0].width as usize),
                    app.palette.style_muted(),
                )),
                log_chunks[0],
            );

            if app.logs.is_empty() {
                f.render_widget(
                    Paragraph::new(format!("\n  {}", tr(app.lang, Key::EmptyLogs)))
                        .style(app.palette.style_muted()),
                    log_chunks[1],
                );
            } else {
                let w = log_chunks[1].width.saturating_sub(2) as usize;
                let items: Vec<ListItem> = app
                    .logs
                    .iter()
                    .map(|e| {
                        let ts = e.timestamp.get(11..19).unwrap_or(&e.timestamp);
                        let lvl_col = match e.level.as_str() {
                            "E" => app.palette.danger,
                            "W" => app.palette.warning,
                            "D" => app.palette.text_muted,
                            _ => app.palette.success,
                        };
                        let msg_w = w.saturating_sub(26);
                        ListItem::new(Line::from(vec![
                            Span::styled(format!("{} ", ts), app.palette.style_muted()),
                            Span::styled(format!("[{}] ", e.level), Style::default().fg(lvl_col)),
                            Span::styled(format!("{:<11} ", truncate_display(&e.tag, 11)), Style::default().fg(app.palette.accent)),
                            Span::raw(truncate_display(&e.message, msg_w)),
                        ]))
                    })
                    .collect();
                let mut st = ListState::default();
                st.select(Some(app.logs_selected.min(items.len() - 1)));
                f.render_stateful_widget(
                    List::new(items).highlight_style(app.palette.style_selected()),
                    log_chunks[1],
                    &mut st,
                );
            }
        }
        SystemTab::Daemon => {
            let mut lines = vec![
                Line::from(""),
                Line::from(Span::styled("  Background Service", app.palette.style_accent())),
                Line::from(format!("    Address: {} · v{}", app.api.base_url(), app.service_version)),
                Line::from(Span::styled("    [d] Restart Service   [u] Check GitHub Updates   [r] Reset Engines", app.palette.style_muted())),
                Line::from(""),
                Line::from(Span::styled("  Download Engines", app.palette.style_accent())),
            ];
            for pr in &app.providers {
                let col = if pr.status == "healthy" {
                    app.palette.success
                } else {
                    app.palette.warning
                };
                lines.push(Line::from(vec![
                    Span::styled(format!("    {:<16} ", human_provider_name(&pr.provider_id)), Style::default().fg(app.palette.text_primary)),
                    Span::styled(format!("{:<10} ", pr.status), Style::default().fg(col)),
                    Span::styled(format!("OK:{}  Fail:{}", pr.success_count, pr.failure_count), app.palette.style_muted()),
                ]));
            }
            if let Some(ref u) = app.update_info {
                lines.push(Line::from(""));
                lines.push(Line::from(Span::styled("  Release Check", app.palette.style_accent())));
                lines.push(Line::from(format!(
                    "    Current: v{} (b{}) · Latest: {} (b{})",
                    u.current_version, u.current_version_code, u.latest_tag, u.latest_version_code
                )));
            }
            f.render_widget(Paragraph::new(lines).wrap(Wrap { trim: false }), inner);
        }
    }
}


pub(super) fn render_shield(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let st = &app.shield;
    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([
            Constraint::Length(if bp == Breakpoint::Compact { 6 } else { 7 }),
            Constraint::Min(6),
        ])
        .split(area);

    let (status_lbl, status_color) = if st.kill_switch_blocking {
        ("KILL-SWITCH BLOCKED", app.palette.danger)
    } else if st.config.mode == "direct" {
        ("DIRECT (UNPROXIED)", app.palette.text_muted)
    } else {
        ("PROTECTED", app.palette.success)
    };

    let exit_ip = st.exit_ip.as_deref().unwrap_or("—");
    let exit_cc = st.exit_country.as_deref().unwrap_or("");
    let lat_txt = if st.latency_ms > 0 {
        format!("{} ms", st.latency_ms)
    } else {
        "—".into()
    };

    let hero_lines = vec![
        Line::from(vec![
            Span::styled(
                format!(" {} ", status_lbl),
                Style::default().fg(status_color).add_modifier(Modifier::BOLD),
            ),
            Span::styled(" · ", app.palette.style_muted()),
            Span::styled(
                format!("Mode: {}", st.config.mode.to_uppercase()),
                app.palette.style_accent(),
            ),
            Span::styled(" · ", app.palette.style_muted()),
            Span::styled(
                if st.active_route_label.is_empty() {
                    "Direct".to_string()
                } else {
                    st.active_route_label.clone()
                },
                Style::default().fg(app.palette.text_primary),
            ),
        ]),
        Line::from(vec![
            Span::styled(" Exit: ", app.palette.style_muted()),
            Span::styled(
                if exit_cc.is_empty() {
                    exit_ip.to_string()
                } else {
                    format!("{} ({})", exit_ip, exit_cc)
                },
                Style::default().fg(app.palette.text_primary).add_modifier(Modifier::BOLD),
            ),
            Span::styled(format!("  ·  Latency: {}  ·  Rotations: {}", lat_txt, st.total_rotations), app.palette.style_muted()),
        ]),
        Line::from(vec![
            Span::styled(" Tor: ", app.palette.style_muted()),
            Span::styled(
                format!(
                    "{} ({}% · {} · Bridges: {})",
                    if st.tor.state.is_empty() { "stopped" } else { st.tor.state.as_str() },
                    st.tor.bootstrap_percent,
                    st.config.tor_engine_source,
                    st.config.tor_bridge_mode
                ),
                Style::default().fg(app.palette.text_primary),
            ),
        ]),
        Line::from(vec![
            Span::styled(" Shields: ", app.palette.style_muted()),
            Span::styled(
                format!(
                    "Kill-Switch[{}]  Auto-Rotate[{}]  Sticky[{}]  Media[{}]",
                    if st.config.kill_switch_enabled { "ON" } else { "OFF" },
                    if st.config.auto_rotate_on_rate_limit { "ON" } else { "OFF" },
                    if st.config.sticky_session_protection { "ON" } else { "OFF" },
                    if st.config.routing_scope.media_downloads { "Shield" } else { "Fast Direct" },
                ),
                app.palette.style_muted(),
            ),
        ]),
    ];

    let hero = Paragraph::new(hero_lines)
        .block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(app.palette.style_border(true))
                .title(format!(" {} · [m] Mode  [r] New IP  [t] Test ", tr(app.lang, Key::NavShield))),
        )
        .wrap(Wrap { trim: true });
    f.render_widget(hero, chunks[0]);

    let pool_block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(false))
        .title(format!(
            " Proxy Pool ({} healthy / {} total) · [a] Add  [Space] Toggle  [Enter] Select & Test  [d] Remove ",
            st.healthy_proxy_count,
            st.proxies.len()
        ));
    let pool_inner = pool_block.inner(chunks[1]);
    f.render_widget(pool_block, chunks[1]);

    if st.proxies.is_empty() {
        let empty = Paragraph::new("No personal proxies configured. Press [a] to add a SOCKS5 / HTTP proxy URI, or press [m] for Tor Shield.")
            .style(app.palette.style_muted())
            .wrap(Wrap { trim: true });
        f.render_widget(empty, pool_inner);
    } else {
        let items: Vec<ListItem> = st
            .proxies
            .iter()
            .map(|p| {
                let is_active = st.active_proxy_id.as_deref() == Some(p.id.as_str());
                let badge_col = if !p.enabled {
                    app.palette.text_muted
                } else if p.status == "healthy" {
                    app.palette.success
                } else if p.status == "cooldown" || p.status == "degraded" {
                    app.palette.warning
                } else if p.status == "offline" {
                    app.palette.danger
                } else {
                    app.palette.text_muted
                };
                let marker = if is_active { "★ " } else { "  " };
                let lat = if p.latency_ms > 0 {
                    format!("{}ms", p.latency_ms)
                } else {
                    "—".into()
                };
                let exit = p.exit_ip.as_deref().unwrap_or("—");
                ListItem::new(Line::from(vec![
                    Span::styled(marker, app.palette.style_accent()),
                    Span::styled(
                        format!("{:<26} ", truncate_display(&p.safe_uri, 26)),
                        Style::default().fg(app.palette.text_primary).add_modifier(Modifier::BOLD),
                    ),
                    Span::styled(
                        format!("[{:<8}] ", if p.enabled { p.status.as_str() } else { "disabled" }),
                        Style::default().fg(badge_col),
                    ),
                    Span::styled(format!("{:<7} {}", lat, exit), app.palette.style_muted()),
                ]))
            })
            .collect();
        let mut state = ListState::default();
        state.select(Some(app.shield_selected.min(items.len().saturating_sub(1))));
        f.render_stateful_widget(
            List::new(items).highlight_style(app.palette.style_selected()),
            pool_inner,
            &mut state,
        );
    }
}

