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
    let widget = List::new(items).highlight_style(app.palette.style_selected());
    f.render_stateful_widget(widget, inner, &mut state);
}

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

    let mut filter_spans = Vec::new();
    for flt in DownloadFilter::ALL {
        let active = flt == app.download_filter;
        filter_spans.push(Span::styled(
            format!("[{}] ", flt.label(l)),
            if active {
                app.palette.style_accent()
            } else {
                app.palette.style_muted()
            },
        ));
    }
    let summary_line = Line::from(vec![
        Span::styled(
            format!("{}: {} ", tr(l, Key::Active), s.active),
            Style::default().fg(app.palette.accent).add_modifier(Modifier::BOLD),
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
                    format!(
                        "  {} · {}",
                        tr(l, Key::Completed),
                        format_bytes(d.file_size_bytes.max(0) as u64)
                    ),
                    Style::default().fg(app.palette.success),
                )),
                "failed" => Line::from(Span::styled(
                    truncate_display(
                        &format!(
                            "  {} · {}",
                            tr(l, Key::Failed),
                            d.error.as_deref().unwrap_or("[r]")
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
            " {} · {}: {} {} · [g] {} ",
            tr(l, Key::NavAlerts),
            tr(l, Key::HdrUnread),
            app.notifications.unread_count,
            if app.notif_unread_only { tr(l, Key::AlertsUnreadOnly) } else { "" },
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
    let l = app.lang;
    let gw = &app.gateway;
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(
            " {} · {} · {}: {} ",
            tr(l, Key::NavGateway),
            if gw.is_operational { tr(l, Key::Ready) } else { tr(l, Key::Off) },
            tr(l, Key::ShieldMode),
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
    let mut quota_line = vec![Span::styled(format!(" {}: ", tr(l, Key::GatewayQuota)), app.palette.style_muted())];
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
        Span::styled(format!(" {}: ", tr(l, Key::GatewayScopes)), app.palette.style_muted()),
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
        Span::styled(format!(" {}: ", tr(l, Key::GatewayEndpoint)), app.palette.style_muted()),
        Span::styled(
            truncate_display(&gw.base_url, chunks[0].width.saturating_sub(14) as usize),
            Style::default().fg(app.palette.text_primary),
        ),
    ]);
    let test_line = if let Some(ref rep) = app.gateway_last_test {
        Line::from(Span::styled(
            format!(
                " {}: {} (HTTP {} · {} ms)",
                tr(l, Key::GatewayLastTest),
                if rep.ok { "OK" } else { tr(l, Key::Failed) },
                rep.http_code,
                rep.latency_ms
            ),
            Style::default().fg(if rep.ok { app.palette.success } else { app.palette.danger }),
        ))
    } else {
        Line::from(Span::styled(format!(" {}", tr(l, Key::GatewayTestHint)), app.palette.style_muted()))
    };

    f.render_widget(
        Paragraph::new(vec![Line::from(quota_line), scope_line, endpoint_line, test_line]),
        chunks[0],
    );

    if gw.keys.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::EmptyGatewayKeys)))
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
    let l = app.lang;
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(" {} ", tr(l, Key::NavAccount)));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let sess_ok = app.settings.has_session_cookie;
    let pin_on = app.auth.enabled;
    let lines = vec![
        Line::from(""),
        Line::from(Span::styled(format!("  {}", tr(l, Key::AccSessionTitle)), app.palette.style_accent())),
        Line::from(vec![
            Span::styled(format!("    {}: ", tr(l, Key::Status)), app.palette.style_muted()),
            Span::styled(
                if sess_ok { tr(l, Key::Connected) } else { tr(l, Key::NotLinked) },
                Style::default().fg(if sess_ok { app.palette.success } else { app.palette.warning }),
            ),
        ]),
        Line::from(Span::styled(format!("    {}", tr(l, Key::AccSessionActions)), app.palette.style_muted())),
        Line::from(""),
        Line::from(Span::styled(format!("  {}", tr(l, Key::AccPinTitle)), app.palette.style_accent())),
        Line::from(vec![
            Span::styled(format!("    {}: ", tr(l, Key::Status)), app.palette.style_muted()),
            Span::styled(
                if pin_on {
                    format!("{} ({}: {} min)", tr(l, Key::Enabled), tr(l, Key::AccAutoLock), app.auth.timeout_minutes)
                } else {
                    tr(l, Key::Disabled).to_string()
                },
                Style::default().fg(if pin_on { app.palette.success } else { app.palette.warning }),
            ),
        ]),
        Line::from(Span::styled(format!("    {}", tr(l, Key::AccPinActions)), app.palette.style_muted())),
        Line::from(""),
        Line::from(Span::styled(format!("  {}", tr(l, Key::AccVaultTitle)), app.palette.style_accent())),
        Line::from(vec![
            Span::styled(format!("    {}:  ", tr(l, Key::AccVaultLabel)), app.palette.style_muted()),
            Span::styled(
                if app.auth.vault_isolated {
                    tr(l, Key::VaultProtected)
                } else {
                    tr(l, Key::VaultStandard)
                },
                Style::default().fg(app.palette.success),
            ),
        ]),
    ];
    f.render_widget(Paragraph::new(lines).wrap(Wrap { trim: false }), inner);
}

pub(super) fn render_storage(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let l = app.lang;
    let st = &app.storage;
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(
            " {} · {} ",
            tr(l, Key::NavStorage),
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
        Span::styled(format!(" {}: {} ", tr(l, Key::StorageArchives), format_bytes(st.archives_bytes)), Style::default().fg(app.palette.accent)),
        Span::styled(format!("· {}: {} ", tr(l, Key::StorageDb), format_bytes(st.db_bytes)), Style::default().fg(app.palette.success)),
        Span::styled(format!("· {}: {} ", tr(l, Key::StorageCache), format_bytes(st.repost_cache_bytes + st.comment_cache_bytes)), Style::default().fg(app.palette.warning)),
        Span::styled(format!("· Logs: {} ", format_bytes(st.logs_bytes)), Style::default().fg(app.palette.danger)),
        Span::styled(format!("· Orphans: {}", format_bytes(st.orphan_bytes)), Style::default().fg(app.palette.danger)),
    ]);
    let vault_line = Line::from(Span::styled(
        format!(
            " {}: {} · [z] ZIP · [m] Media · [l] Logs · [c] Cache · [o] Orphans",
            tr(l, Key::AccVaultLabel),
            if st.vault_isolated { tr(l, Key::VaultProtected) } else { tr(l, Key::VaultStandard) }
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
                    "@{} · {} ({} {})",
                    t.username,
                    format_bytes(t.total_bytes),
                    t.file_count,
                    tr(l, Key::StorageFiles)
                )
            } else {
                format!(
                    "@{:<18} {:>9}  {} {:>8}  Reels {:>8}  {} {:>4}",
                    truncate_display(&t.username, 18),
                    format_bytes(t.total_bytes),
                    tr(l, Key::LblPosts),
                    format_bytes(t.posts_bytes),
                    format_bytes(t.reels_bytes),
                    tr(l, Key::StorageFiles),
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
    let l = app.lang;
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(" {} · [Enter] ", tr(l, Key::NavBackup)));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let options = [
        (tr(l, Key::BackupFullJson), tr(l, Key::BackupFullJsonDesc)),
        (tr(l, Key::BackupTargetsJson), tr(l, Key::BackupTargetsJsonDesc)),
        (tr(l, Key::BackupTargetsCsv), tr(l, Key::BackupTargetsCsvDesc)),
        (tr(l, Key::BackupRestoreMerge), tr(l, Key::BackupRestoreMergeDesc)),
        (tr(l, Key::BackupRestoreSkip), tr(l, Key::BackupRestoreSkipDesc)),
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
    let l = app.lang;
    let t_set = tr(l, Key::SysTabSettings);
    let t_log = tr(l, Key::SysTabLogs);
    let t_dae = tr(l, Key::SysTabDaemon);
    let tabs = format!(
        " {}  {}  {} · [←/→] ",
        if app.system_tab == SystemTab::Settings { format!("[{}]", t_set) } else { t_set.to_string() },
        if app.system_tab == SystemTab::Logs { format!("[{}]", t_log) } else { t_log.to_string() },
        if app.system_tab == SystemTab::Daemon { format!("[{}]", t_dae) } else { t_dae.to_string() },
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
            let unlim = |n: i64| if n <= 0 { "∞".to_string() } else { n.to_string() };
            let rows: Vec<(&str, String)> = vec![
                (tr(l, Key::SetSpeedPreset), s.archiver_speed_preset.clone()),
                (tr(l, Key::SetDownloadWorkers), s.download_workers.to_string()),
                (tr(l, Key::SetMaxPostsLimit), unlim(s.max_posts_sync_limit)),
                (tr(l, Key::SetAutoDownload), on_off(l, s.auto_download_media).into()),
                (tr(l, Key::SetVideoQuality), s.yt_dlp_quality.clone()),
                (tr(l, Key::SetVideoEngine), on_off(l, s.yt_dlp_enabled).into()),
                (tr(l, Key::SetCommentConcurrency), s.comment_archive_concurrency.to_string()),
                (tr(l, Key::SetCommentMaxPerPost), unlim(s.comment_archive_max_per_post)),
                (tr(l, Key::SetFollowerPool), s.pool_mode.clone()),
                (tr(l, Key::SetPoolDigest), format!("{}m", s.pool_digest_minutes)),
                (tr(l, Key::SetPoolCooldown), format!("{}m", s.pool_cooldown_minutes)),
                (tr(l, Key::SetAntiFlicker), on_off(l, s.pool_anti_flicker).into()),
                (tr(l, Key::SetCompletenessGuard), on_off(l, s.list_completeness_guard).into()),
                (tr(l, Key::SetRepostsTracking), on_off(l, s.reposts_enabled).into()),
                (tr(l, Key::SetCacheReposts), on_off(l, s.reposts_cache_on_open).into()),
                (tr(l, Key::SetLogMaxEntries), unlim(s.log_max_entries)),
                (tr(l, Key::SetLogMinLevel), if s.log_min_level.is_empty() { "D".into() } else { s.log_min_level.clone() }),
                (tr(l, Key::SetTermuxAlerts), on_off(l, s.enable_termux_api).into()),
                (
                    tr(l, Key::SetTelegramToken),
                    if s.telegram_bot_token.is_empty() { tr(l, Key::NotSet).into() } else { tr(l, Key::Configured).into() },
                ),
                (
                    tr(l, Key::SetTelegramChatId),
                    if s.telegram_chat_id.is_empty() { tr(l, Key::NotSet).into() } else { s.telegram_chat_id.clone() },
                ),
                (tr(l, Key::SetLanguage), app.lang.code().to_uppercase()),
                (tr(l, Key::SetTheme), app.cfg.theme.as_str().to_string()),
                (
                    tr(l, Key::SetExportDir),
                    if app.cfg.default_export_dir.trim().is_empty() {
                        ".".to_string()
                    } else {
                        app.cfg.default_export_dir.clone()
                    },
                ),
                (tr(l, Key::SetAskExportPath), on_off(l, app.cfg.ask_export_path).into()),
            ];
            let items: Vec<ListItem> = rows
                .iter()
                .map(|(k, v)| {
                    ListItem::new(Line::from(vec![
                        Span::styled(format!("  {:<28} ", truncate_display(k, 28)), app.palette.style_muted()),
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
                .constraints([Constraint::Length(2), Constraint::Min(3)])
                .split(inner);

            // Live Diagnostic Health Strip (Session · Cloud API · Shield)
            let sess_col = if app.settings.has_session_cookie { app.palette.success } else { app.palette.warning };
            let gw_col = if app.gateway.is_operational { app.palette.success } else { app.palette.text_muted };
            let sh_col = if app.shield.kill_switch_blocking {
                app.palette.danger
            } else if app.shield.config.mode != "direct" {
                app.palette.success
            } else {
                app.palette.text_muted
            };
            let diag_line = Line::from(vec![
                Span::styled(format!("  {}: ", tr(l, Key::LogsDiagSession)), app.palette.style_muted()),
                Span::styled(
                    if app.settings.has_session_cookie { tr(l, Key::Connected) } else { tr(l, Key::NotLinked) },
                    Style::default().fg(sess_col).add_modifier(Modifier::BOLD),
                ),
                Span::styled(format!("  ·  {}: ", tr(l, Key::LogsDiagGateway)), app.palette.style_muted()),
                Span::styled(
                    if app.gateway.is_operational { tr(l, Key::Ready) } else { tr(l, Key::Off) },
                    Style::default().fg(gw_col).add_modifier(Modifier::BOLD),
                ),
                Span::styled(format!("  ·  {}: ", tr(l, Key::LogsDiagShield)), app.palette.style_muted()),
                Span::styled(
                    format!(
                        "{}{}",
                        app.shield.config.mode.to_uppercase(),
                        if app.shield.kill_switch_blocking { " [BLK]" } else { "" }
                    ),
                    Style::default().fg(sh_col).add_modifier(Modifier::BOLD),
                ),
            ]);

            let lvl_lbl = if app.logs_problems_only {
                "W+E"
            } else {
                app.logs_level.as_deref().unwrap_or(tr(l, Key::All))
            };
            let cat_lbl = if app.logs_network_only {
                tr(l, Key::LogsCategoryNetwork)
            } else {
                tr(l, Key::LogsCategoryAll)
            };
            let search_lbl = if app.logs_search.trim().is_empty() {
                String::new()
            } else {
                format!(" · /\"{}\"", truncate_display(&app.logs_search, 14))
            };
            let filter_line = Line::from(vec![
                Span::styled(format!("  {}: ", tr(l, Key::LogsLevel)), app.palette.style_muted()),
                Span::styled(format!("[{}] ", lvl_lbl), app.palette.style_accent()),
                Span::styled(
                    format!("[n:{}] ", cat_lbl),
                    if app.logs_network_only { app.palette.style_selected() } else { app.palette.style_muted() },
                ),
                Span::styled(
                    format!("[w:{}] ", tr(l, Key::LogsProblemsOnly)),
                    if app.logs_problems_only { Style::default().fg(app.palette.warning).add_modifier(Modifier::BOLD) } else { app.palette.style_muted() },
                ),
                Span::styled(
                    format!(
                        "{}· {}: {} ({} {})",
                        search_lbl,
                        tr(l, Key::LogsFollow),
                        if app.logs_follow { "ON" } else { "OFF" },
                        app.logs.len(),
                        tr(l, Key::LogsEntries)
                    ),
                    app.palette.style_muted(),
                ),
            ]);
            f.render_widget(Paragraph::new(vec![diag_line, filter_line]), log_chunks[0]);

            if app.logs.is_empty() {
                f.render_widget(
                    Paragraph::new(format!("\n  {}", tr(l, Key::EmptyLogs)))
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
                Line::from(Span::styled(format!("  {}", tr(l, Key::DaemonServiceTitle)), app.palette.style_accent())),
                Line::from(format!("    {}: {} · v{}", tr(l, Key::DaemonAddress), app.api.base_url(), app.service_version)),
                Line::from(Span::styled("    [d] Restart   [u] GitHub Updates   [r] Reset Engines", app.palette.style_muted())),
                Line::from(""),
                Line::from(Span::styled(format!("  {}", tr(l, Key::DaemonEnginesTitle)), app.palette.style_accent())),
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
                lines.push(Line::from(Span::styled(format!("  {}", tr(l, Key::DaemonReleaseTitle)), app.palette.style_accent())));
                lines.push(Line::from(format!(
                    "    v{} (b{}) · {} (b{})",
                    u.current_version, u.current_version_code, u.latest_tag, u.latest_version_code
                )));
            }
            f.render_widget(Paragraph::new(lines).wrap(Wrap { trim: false }), inner);
        }
    }
}

pub(super) fn render_shield(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let l = app.lang;
    let st = &app.shield;
    let has_err = st.tor.error_message.as_deref().is_some_and(|e| !e.trim().is_empty());
    let hero_h = if bp == Breakpoint::Compact {
        if has_err { 8 } else { 7 }
    } else if has_err {
        9
    } else {
        8
    };
    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(hero_h), Constraint::Min(6)])
        .split(area);

    let (status_lbl, status_color) = if st.kill_switch_blocking {
        (tr(l, Key::ShieldBlocked), app.palette.danger)
    } else if st.config.mode == "direct" {
        (tr(l, Key::ShieldDirect), app.palette.text_muted)
    } else {
        (tr(l, Key::ShieldProtected), app.palette.success)
    };

    let exit_ip = st.exit_ip.as_deref().unwrap_or("—");
    let exit_cc = st.exit_country.as_deref().unwrap_or("");
    let lat_txt = if st.latency_ms > 0 {
        format!("{} ms", st.latency_ms)
    } else {
        "—".into()
    };

    let tor_endpoint = if st.config.tor_engine_source == "external" {
        format!("external {}:{}", st.config.external_tor_host, st.config.external_tor_port)
    } else {
        st.config.tor_engine_source.clone()
    };
    let bin_badge = |name: &str, ok: bool| -> Span<'static> {
        let sym = if ok { "✓" } else { "✕" };
        Span::styled(
            format!("{}{} ", name, sym),
            Style::default().fg(if ok { app.palette.success } else { app.palette.warning }),
        )
    };

    let mut hero_lines = vec![
        Line::from(vec![
            Span::styled(
                format!(" {} ", status_lbl),
                Style::default().fg(status_color).add_modifier(Modifier::BOLD),
            ),
            Span::styled(" · ", app.palette.style_muted()),
            Span::styled(
                format!("{}: {}", tr(l, Key::ShieldMode), st.config.mode.to_uppercase()),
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
            Span::styled(format!(" {}: ", tr(l, Key::ShieldExit)), app.palette.style_muted()),
            Span::styled(
                if exit_cc.is_empty() {
                    exit_ip.to_string()
                } else {
                    format!("{} ({})", exit_ip, exit_cc)
                },
                Style::default().fg(app.palette.text_primary).add_modifier(Modifier::BOLD),
            ),
            Span::styled(
                format!(
                    "  ·  {}: {}  ·  {}: {}",
                    tr(l, Key::ShieldLatency),
                    lat_txt,
                    tr(l, Key::ShieldRotations),
                    st.total_rotations
                ),
                app.palette.style_muted(),
            ),
        ]),
        Line::from(vec![
            Span::styled(format!(" {}: ", tr(l, Key::ShieldTor)), app.palette.style_muted()),
            Span::styled(
                format!(
                    "{} ({}% · {} · {}: {}{})  ",
                    if st.tor.state.is_empty() { "stopped" } else { st.tor.state.as_str() },
                    st.tor.bootstrap_percent,
                    tor_endpoint,
                    tr(l, Key::ShieldBridges),
                    st.config.tor_bridge_mode,
                    if st.config.custom_bridge_lines.is_empty() {
                        String::new()
                    } else {
                        format!(" ({})", st.config.custom_bridge_lines.len())
                    }
                ),
                Style::default().fg(app.palette.text_primary),
            ),
            Span::styled(format!("{}: ", tr(l, Key::ShieldBinaries)), app.palette.style_muted()),
            bin_badge("tor", st.tor_binary_installed),
            bin_badge("snowflake", st.snowflake_installed),
            bin_badge("obfs4", st.obfs4_installed),
        ]),
        Line::from(vec![
            Span::styled(format!(" {}: ", tr(l, Key::ShieldRouting)), app.palette.style_muted()),
            scope_pill(&app.palette, "[A]API", st.config.routing_scope.instagram_api),
            Span::raw(" "),
            scope_pill(&app.palette, "[W]Web", st.config.routing_scope.webview),
            Span::raw(" "),
            scope_pill(
                &app.palette,
                if st.config.routing_scope.media_downloads { "[s]Media:Shield" } else { "[s]Media:Direct" },
                st.config.routing_scope.media_downloads,
            ),
            Span::raw(" "),
            scope_pill(&app.palette, "[G]Gateway", st.config.routing_scope.gateway_and_updates),
        ]),
        Line::from(vec![
            Span::styled(" ", app.palette.style_muted()),
            scope_pill(&app.palette, &format!("[K]{}", tr(l, Key::ShieldKillSwitch)), st.config.kill_switch_enabled),
            Span::raw("  "),
            scope_pill(&app.palette, &format!("[o]{}", tr(l, Key::ShieldAutoRotate)), st.config.auto_rotate_on_rate_limit),
            Span::raw("  "),
            scope_pill(&app.palette, &format!("[y]{}", tr(l, Key::ShieldSticky)), st.config.sticky_session_protection),
        ]),
    ];

    if let Some(ref err) = st.tor.error_message {
        if !err.trim().is_empty() {
            hero_lines.push(Line::from(Span::styled(
                format!(
                    " ! {}: {}",
                    tr(l, Key::ShieldTorError),
                    truncate_display(err, chunks[0].width.saturating_sub(18) as usize)
                ),
                Style::default().fg(app.palette.danger).add_modifier(Modifier::BOLD),
            )));
        }
    }

    let hero = Paragraph::new(hero_lines)
        .block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(app.palette.style_border(true))
                .title(format!(" {} · [m] {}  [r] IP  [t] Test  [x] Tor  [E] ExtTor ", tr(l, Key::NavShield), tr(l, Key::ShieldMode))),
        )
        .wrap(Wrap { trim: true });
    f.render_widget(hero, chunks[0]);

    let pool_block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(false))
        .title(format!(
            " {} ({} {} / {} {}) · [a] +  [Space] +/-  [Enter] Test  [T] Test All  [d] - ",
            tr(l, Key::ShieldProxyPool),
            st.healthy_proxy_count,
            tr(l, Key::ShieldHealthy),
            st.proxies.len(),
            tr(l, Key::ShieldTotal)
        ));
    let pool_inner = pool_block.inner(chunks[1]);
    f.render_widget(pool_block, chunks[1]);

    if st.proxies.is_empty() {
        let empty = Paragraph::new(format!(" {}", tr(l, Key::ShieldEmptyProxies)))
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
