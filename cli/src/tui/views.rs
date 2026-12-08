use ratatui::layout::{Alignment, Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, ListState, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{tr, Key};
use crate::output::table::truncate_display;
use crate::output::{
    format_bytes, format_count, format_relative_time, format_speed, human_provider_name,
    render_sparkline,
};
use crate::theme::{logo_tui_lines, LogoSize};
use crate::tui::app::*;
use crate::tui::layout::{centered_rect, split_frame, Breakpoint};
use crate::tui::widgets::{progress_spans, render_modal, render_toast, segmented_bar_spans};

pub fn render(f: &mut Frame, app: &App) {
    let area = f.area();
    if app.palette.bg_canvas != ratatui::style::Color::Reset {
        f.render_widget(
            Block::default().style(Style::default().bg(app.palette.bg_canvas)),
            area,
        );
    }

    let bp = Breakpoint::classify(area);
    if bp == Breakpoint::Micro {
        render_micro_guard(f, area, app);
        return;
    }

    match app.screen {
        Screen::Offline => render_offline_screen(f, area, app),
        Screen::Locked => render_lock_screen(f, area, app),
        Screen::ProfileDetail => render_profile_detail(f, area, app, bp),
        Screen::Main => render_main_studio(f, area, app),
    }

    if let Some(ref modal) = app.modal {
        let matches = if let Modal::CommandPalette { ref query, .. } = modal {
            app.build_palette_matches(query)
        } else {
            Vec::new()
        };
        render_modal(f, area, &app.palette, app.lang, modal, &matches);
    }
    if let Some(ref toast) = app.toast {
        render_toast(f, area, &app.palette, toast);
    }
}

fn render_micro_guard(f: &mut Frame, area: Rect, app: &App) {
    let msg = format!(
        "{}\n({}x{})",
        tr(app.lang, Key::MicroScreenHint),
        area.width,
        area.height
    );
    let p = Paragraph::new(msg)
        .alignment(Alignment::Center)
        .style(app.palette.style_muted())
        .wrap(Wrap { trim: true });
    f.render_widget(p, area);
}

fn render_offline_screen(f: &mut Frame, area: Rect, app: &App) {
    let wide_card = area.width >= 60;
    let rect = centered_rect(if wide_card { 84 } else { 94 }, if wide_card { 18 } else { 16 }, area);
    let logo_size = if rect.width >= 56 {
        LogoSize::Full
    } else if rect.width >= 42 {
        LogoSize::Compact
    } else {
        LogoSize::Mini
    };
    let meta = vec![
        format!("INSTALOGGER  v{}", app.service_version),
        tr(app.lang, Key::AppTagline).to_string(),
        format!("○ {} · {}", tr(app.lang, Key::StatusOffline), app.api.base_url()),
        String::new(),
        tr(app.lang, Key::OfflineTitle).to_string(),
    ];
    let mut lines = logo_tui_lines(&app.palette, logo_size, &meta);
    lines.push(Line::from(""));
    lines.push(Line::from(Span::styled(
        if app.starting_daemon {
            "Starting background service..."
        } else {
            tr(app.lang, Key::OfflineSubtitle)
        },
        app.palette.style_muted(),
    )));
    lines.push(Line::from(""));
    lines.push(Line::from(vec![
        Span::styled(tr(app.lang, Key::OfflineStartHint), app.palette.style_accent()),
        Span::raw("   "),
        Span::styled(tr(app.lang, Key::OfflineRetryHint), Style::default().fg(app.palette.text_primary)),
        Span::raw("   "),
        Span::styled(format!("[q] {}", tr(app.lang, Key::Quit)), app.palette.style_muted()),
    ]));

    let p = Paragraph::new(lines)
        .block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(app.palette.style_border(true))
                .padding(ratatui::widgets::Padding::new(2, 2, 1, 1)),
        )
        .wrap(Wrap { trim: false });
    f.render_widget(p, rect);
}

fn render_lock_screen(f: &mut Frame, area: Rect, app: &App) {
    let wide_card = area.width >= 60;
    let rect = centered_rect(if wide_card { 84 } else { 94 }, if wide_card { 19 } else { 17 }, area);
    let logo_size = if rect.width >= 56 {
        LogoSize::Full
    } else if rect.width >= 42 {
        LogoSize::Compact
    } else {
        LogoSize::Mini
    };
    let meta = vec![
        "INSTALOGGER".to_string(),
        tr(app.lang, Key::LockTitle).to_string(),
        format!(
            "{} · {}m",
            if app.auth.vault_isolated {
                tr(app.lang, Key::VaultProtected)
            } else {
                tr(app.lang, Key::VaultStandard)
            },
            app.auth.timeout_minutes
        ),
    ];
    let mut lines = logo_tui_lines(&app.palette, logo_size, &meta);
    lines.push(Line::from(""));
    lines.push(Line::from(Span::styled(
        tr(app.lang, Key::LockSubtitle),
        app.palette.style_muted(),
    )));
    let dot = if app.palette.unicode { "● " } else { "* " };
    let masked = if app.pin_buffer.is_empty() {
        "_ _ _ _".to_string()
    } else {
        dot.repeat(app.pin_buffer.len())
    };
    lines.push(Line::from(""));
    lines.push(Line::from(vec![
        Span::styled(format!("{}: ", tr(app.lang, Key::LockEnterPin)), app.palette.style_accent()),
        Span::styled(
            masked,
            Style::default()
                .fg(app.palette.text_primary)
                .add_modifier(Modifier::BOLD),
        ),
    ]));
    if let Some(ref err) = app.lock_error {
        lines.push(Line::from(Span::styled(
            err.clone(),
            Style::default().fg(app.palette.danger),
        )));
    }
    lines.push(Line::from(""));
    lines.push(Line::from(Span::styled(
        "[0-9] Enter PIN   [Enter] Unlock   [q] Quit",
        app.palette.style_muted(),
    )));

    let p = Paragraph::new(lines)
        .block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(app.palette.style_border(true))
                .padding(ratatui::widgets::Padding::new(2, 2, 1, 1)),
        )
        .wrap(Wrap { trim: false });
    f.render_widget(p, rect);
}

fn render_main_studio(f: &mut Frame, area: Rect, app: &App) {
    let zones = split_frame(area, app.show_inspector);

    // Navigation
    if let Some(nav_rect) = zones.nav {
        if zones.bp == Breakpoint::Wide {
            render_nav_sidebar(f, nav_rect, app);
        } else {
            render_nav_topbar(f, nav_rect, app);
        }
    }

    // Header
    render_header(f, zones.header, app, zones.bp);

    // Main workspace
    match app.workspace {
        Workspace::Profiles => render_profiles(f, zones.main, app, zones.bp),
        Workspace::Downloads => render_downloads(f, zones.main, app, zones.bp),
        Workspace::Alerts => render_alerts(f, zones.main, app, zones.bp),
        Workspace::Trackers => render_trackers(f, zones.main, app, zones.bp),
        Workspace::Gateway => render_gateway(f, zones.main, app, zones.bp),
        Workspace::Shield => render_shield(f, zones.main, app, zones.bp),
        Workspace::Account => render_account(f, zones.main, app),
        Workspace::Storage => render_storage(f, zones.main, app, zones.bp),
        Workspace::Backup => render_backup(f, zones.main, app),
        Workspace::System => render_system(f, zones.main, app),
    }

    // Optional Right Inspector (Wide breakpoint)
    if let Some(insp) = zones.inspector {
        render_inspector(f, insp, app);
    }

    // Context-sensitive Footer Keybar
    render_footer(f, zones.footer, app, zones.bp);
}

fn render_nav_sidebar(f: &mut Frame, area: Rect, app: &App) {
    let items: Vec<ListItem> = Workspace::ALL
        .iter()
        .enumerate()
        .map(|(i, &ws)| {
            let badge = match ws {
                Workspace::Profiles => format!("[{}]", app.targets.len()),
                Workspace::Downloads => {
                    let act = app.downloads.summary.active + app.downloads.summary.queued;
                    if act > 0 { format!("[{}]", act) } else { String::new() }
                }
                Workspace::Alerts => {
                    if app.notifications.unread_count > 0 {
                        format!("[{}!]", app.notifications.unread_count)
                    } else {
                        String::new()
                    }
                }
                Workspace::Trackers => {
                    if !app.trackers.is_empty() {
                        format!("[{}]", app.trackers.len())
                    } else {
                        String::new()
                    }
                }
                Workspace::Gateway => {
                    if app.gateway.is_operational {
                        "[OK]".to_string()
                    } else {
                        String::new()
                    }
                }
                Workspace::Shield => {
                    if app.shield.kill_switch_blocking {
                        "[BLK]".to_string()
                    } else if app.shield.config.mode != "direct" {
                        format!("[{}]", app.shield.config.mode.to_uppercase())
                    } else {
                        String::new()
                    }
                }
                Workspace::Storage => {
                    if app.storage.total_bytes > 0 {
                        format_bytes(app.storage.total_bytes)
                    } else {
                        String::new()
                    }
                }
                _ => String::new(),
            };
            let prefix = if ws == app.workspace { ">" } else { " " };
            let key_lbl = if i == 9 { "0".to_string() } else { (i + 1).to_string() };
            let text = format!("{}{} {:<11} {}", prefix, key_lbl, truncate_display(ws.label(app.lang), 11), badge);
            let style = if ws == app.workspace {
                app.palette.style_selected()
            } else {
                Style::default().fg(app.palette.text_primary)
            };
            ListItem::new(Line::from(Span::styled(text, style)))
        })
        .collect();

    let mark = if app.palette.unicode { "◉" } else { "(*)" };
    let title = format!(" {} INSTALOGGER ", mark);
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(false))
        .title(Span::styled(
            title,
            Style::default()
                .fg(app.palette.brand_gradient_color(0.35))
                .add_modifier(Modifier::BOLD),
        ));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Min(9), Constraint::Length(2)])
        .split(inner);

    f.render_widget(List::new(items), chunks[0]);

    let ws_dot = if app.ws_connected {
        Span::styled(
            if app.palette.unicode { "● " } else { "* " },
            Style::default().fg(app.palette.success),
        )
    } else {
        Span::styled(
            if app.palette.unicode { "◌ " } else { ". " },
            Style::default().fg(app.palette.warning),
        )
    };
    let host_short = app
        .api
        .base_url()
        .trim_start_matches("http://")
        .trim_start_matches("https://");
    let status = Paragraph::new(vec![
        Line::from(vec![
            ws_dot,
            Span::styled(
                format!("{} {}", tr(app.lang, Key::StatusLive), truncate_display(host_short, 13)),
                app.palette.style_muted(),
            ),
        ]),
        Line::from(Span::styled(
            format!("v{}", app.service_version),
            app.palette.style_muted(),
        )),
    ]);
    f.render_widget(status, chunks[1]);
}

fn render_nav_topbar(f: &mut Frame, area: Rect, app: &App) {
    let mut spans = Vec::new();
    for (i, &ws) in Workspace::ALL.iter().enumerate() {
        let is_cur = ws == app.workspace;
        let key_lbl = if i == 9 { "0".to_string() } else { (i + 1).to_string() };
        let label = format!(" {}:{} ", key_lbl, truncate_display(ws.label(app.lang), 8));
        spans.push(Span::styled(
            label,
            if is_cur {
                app.palette.style_selected()
            } else {
                app.palette.style_muted()
            },
        ));
    }
    let p = Paragraph::new(Line::from(spans)).block(
        Block::default()
            .borders(Borders::BOTTOM)
            .border_style(app.palette.style_border(false)),
    );
    f.render_widget(p, area);
}

fn render_header(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let live_dot = if app.ws_connected {
        Span::styled(
            if app.palette.unicode { "● " } else { "[LIVE] " },
            Style::default().fg(app.palette.success),
        )
    } else {
        Span::styled(
            if app.palette.unicode { "○ " } else { "[SYNC] " },
            Style::default().fg(app.palette.warning),
        )
    };

    if bp == Breakpoint::Compact {
        let mark = if app.palette.unicode { "◉" } else { "(*)" };
        let line = Line::from(vec![
            Span::styled(
                mark,
                Style::default()
                    .fg(app.palette.brand_gradient_color(0.4))
                    .add_modifier(Modifier::BOLD),
            ),
            Span::raw(" "),
            live_dot,
            Span::styled(
                format!(
                    "[{}/9] {}",
                    (app.workspace as usize) + 1,
                    app.workspace.label(app.lang)
                ),
                Style::default()
                    .fg(app.palette.text_primary)
                    .add_modifier(Modifier::BOLD),
            ),
            Span::raw("  "),
            Span::styled(
                if app.downloads.summary.active > 0 {
                    format!("↓{}", app.downloads.summary.active)
                } else if app.notifications.unread_count > 0 {
                    format!("!{}", app.notifications.unread_count)
                } else {
                    String::new()
                },
                Style::default().fg(app.palette.accent),
            ),
        ]);
        f.render_widget(Paragraph::new(line), area);
        return;
    }

    let dl = &app.downloads.summary;
    let right_meta = format!(
        "Profiles: {} · Active DL: {} ({}) · Unread: {}",
        app.targets.len(),
        dl.active,
        format_speed(dl.total_speed_bps),
        app.notifications.unread_count
    );
    let line = Line::from(vec![
        Span::raw(" "),
        live_dot,
        Span::styled(
            app.workspace.label(app.lang),
            Style::default()
                .fg(app.palette.text_primary)
                .add_modifier(Modifier::BOLD),
        ),
        Span::raw("   "),
        Span::styled(
            truncate_display(&right_meta, area.width.saturating_sub(24) as usize),
            app.palette.style_muted(),
        ),
    ]);
    let p = Paragraph::new(line).block(
        Block::default()
            .borders(Borders::BOTTOM)
            .border_style(app.palette.style_border(false)),
    );
    f.render_widget(p, area);
}

fn render_profiles(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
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

fn render_downloads(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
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

fn render_alerts(f: &mut Frame, area: Rect, app: &App, _bp: Breakpoint) {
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

fn yn(b: bool) -> &'static str {
    if b { "✓" } else { "·" }
}

fn render_trackers(f: &mut Frame, area: Rect, app: &App, _bp: Breakpoint) {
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

fn render_gateway(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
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

fn scope_pill(p: &crate::theme::Palette, label: &str, enabled: bool) -> Span<'static> {
    if enabled {
        Span::styled(label.to_string(), Style::default().fg(p.success))
    } else {
        Span::styled(label.to_string(), p.style_muted())
    }
}

fn render_account(f: &mut Frame, area: Rect, app: &App) {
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

fn render_storage(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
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

fn render_backup(f: &mut Frame, area: Rect, app: &App) {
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

fn render_system(f: &mut Frame, area: Rect, app: &App) {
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
            let w = inner.width.saturating_sub(2) as usize;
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
            if !items.is_empty() {
                st.select(Some(app.logs_selected.min(items.len() - 1)));
            }
            f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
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

fn on_off(b: bool) -> &'static str {
    if b { "Enabled" } else { "Disabled" }
}

fn render_inspector(f: &mut Frame, area: Rect, app: &App) {
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(false))
        .title(" Inspector ");
    let inner = block.inner(area);
    f.render_widget(block, area);

    let lines = match app.workspace {
        Workspace::Profiles => {
            if let Some(t) = app.filtered_targets().get(app.targets_selected) {
                vec![
                    Line::from(Span::styled(format!("@{}", t.username), app.palette.style_accent())),
                    Line::from(Span::styled(t.full_name.clone(), app.palette.style_muted())),
                    Line::from(""),
                    Line::from(format!("Followers: {}", format_count(t.followers_count))),
                    Line::from(format!("Following: {}", format_count(t.following_count))),
                    Line::from(format!("Posts:     {}", format_count(t.media_count))),
                    Line::from(format!("Status:    {}", t.status)),
                    Line::from(format!("Interval:  {}s", t.check_interval_seconds)),
                    Line::from(format!("Session:   {}", t.session_policy)),
                    Line::from(format!("Cloud API: {}", t.api_gateway_policy)),
                    Line::from(""),
                    Line::from(Span::styled("[Enter] Full Profile Studio", app.palette.style_accent())),
                    Line::from(Span::styled("[c] Check  [s] Sync  [p] Pause", app.palette.style_muted())),
                    Line::from(Span::styled("[t] Turbo  [d] Remove", app.palette.style_muted())),
                ]
            } else {
                vec![Line::from(Span::styled("No profile selected", app.palette.style_muted()))]
            }
        }
        Workspace::Downloads => {
            if let Some(d) = app.filtered_downloads().get(app.downloads_selected) {
                vec![
                    Line::from(Span::styled(format!("@{}", d.username), app.palette.style_accent())),
                    Line::from(format!("Item:     {} ({})", d.shortcode, d.media_type)),
                    Line::from(format!("Status:   {}", d.status)),
                    Line::from(format!("Progress: {}%", d.progress)),
                    Line::from(format!("Speed:    {}", format_speed(d.speed_bps))),
                    Line::from(format!("Size:     {}", format_bytes(d.file_size_bytes.max(0) as u64))),
                    Line::from(format!("Engine:   {}", d.provider.as_deref().map(human_provider_name).unwrap_or("-"))),
                    Line::from(""),
                    Line::from(Span::styled(d.error.clone().unwrap_or_default(), Style::default().fg(app.palette.danger))),
                    Line::from(""),
                    Line::from(Span::styled("[p] Pause/Resume  [r] Retry", app.palette.style_muted())),
                    Line::from(Span::styled("[x] Cancel  [c] Clear Done", app.palette.style_muted())),
                ]
            } else {
                vec![Line::from(Span::styled("Queue idle", app.palette.style_muted()))]
            }
        }
        _ => vec![
            Line::from(Span::styled("InstaLogger Studio", app.palette.style_accent())),
            Line::from(""),
            Line::from(format!("Profiles:   {}", app.targets.len())),
            Line::from(format!("Active DL:  {}", app.downloads.summary.active)),
            Line::from(format!("Unread:     {}", app.notifications.unread_count)),
            Line::from(format!("Storage:    {}", format_bytes(app.storage.total_bytes))),
            Line::from(""),
            Line::from(Span::styled("[Ctrl+K / :] Quick Jump", app.palette.style_muted())),
            Line::from(Span::styled("[i] Hide Inspector", app.palette.style_muted())),
            Line::from(Span::styled("[?] All Shortcuts", app.palette.style_muted())),
        ],
    };
    f.render_widget(Paragraph::new(lines).wrap(Wrap { trim: true }), inner);
}

fn render_profile_detail(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(3), Constraint::Min(6), Constraint::Length(1)])
        .split(area);

    let uname = app
        .detail_target
        .as_ref()
        .map(|t| format!("@{}", t.username))
        .unwrap_or_else(|| "Profile".into());

    let mut tab_spans = vec![Span::styled(format!(" {}  ", uname), app.palette.style_accent())];
    for t in ProfileTab::ALL {
        let active = t == app.detail_tab;
        tab_spans.push(Span::styled(
            format!(" {} ", t.title()),
            if active { app.palette.style_selected() } else { app.palette.style_muted() },
        ));
    }
    f.render_widget(
        Paragraph::new(Line::from(tab_spans)).block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(app.palette.style_border(false)),
        ),
        chunks[0],
    );

    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(" {} · {} ", uname, app.detail_tab.title()));
    let inner = block.inner(chunks[1]);
    f.render_widget(block, chunks[1]);

    if let Some(ref t) = app.detail_target {
        match app.detail_tab {
            ProfileTab::Overview => {
                let ranges = ["24h", "7d", "30d", "all"];
                let counts: Vec<i64> = app.detail_history.iter().map(|p| p.followers_count).collect();
                let spark = render_sparkline(
                    &counts,
                    inner.width.saturating_sub(16).clamp(12, 56) as usize,
                    app.palette.unicode,
                );
                let lines = vec![
                    Line::from(vec![
                        Span::styled(format!("  @{} ", t.username), app.palette.style_accent()),
                        Span::styled(t.full_name.clone(), app.palette.style_muted()),
                    ]),
                    Line::from(Span::styled(format!("  {}", t.biography.replace('\n', " / ")), app.palette.style_muted())),
                    Line::from(""),
                    Line::from(format!(
                        "  Followers: {}  ·  Following: {}  ·  Posts: {}",
                        format_count(t.followers_count),
                        format_count(t.following_count),
                        format_count(t.media_count)
                    )),
                    Line::from(format!(
                        "  Status: {}  ·  Privacy: {}  ·  Interval: {}s {}",
                        t.status,
                        if t.is_private { "Private" } else { "Public" },
                        t.check_interval_seconds,
                        if t.turbo_mode { "(Turbo)" } else { "" }
                    )),
                    Line::from(""),
                    Line::from(vec![
                        Span::styled(format!("  Growth ({}) [ / ] : ", ranges[app.detail_range_idx]), app.palette.style_muted()),
                        Span::styled(spark, Style::default().fg(app.palette.success)),
                    ]),
                    Line::from(""),
                    Line::from(Span::styled("  [c] Check Now   [s] Sync Media   [←/→] Switch Tabs   [Esc] Back", app.palette.style_muted())),
                ];
                f.render_widget(Paragraph::new(lines).wrap(Wrap { trim: false }), inner);
            }
            ProfileTab::Media => {
                if app.detail_media.is_empty() {
                    f.render_widget(Paragraph::new(format!("\n  {}", tr(app.lang, Key::EmptyMedia))).style(app.palette.style_muted()), inner);
                } else {
                    let items: Vec<ListItem> = app
                        .detail_media
                        .iter()
                        .map(|m| {
                            let tag = if m.is_vanished { " [VANISHED]" } else { "" };
                            ListItem::new(Line::from(format!(
                                "  [{:<9}] {:<16} {:>9}  {}{}",
                                m.media_type,
                                truncate_display(&m.id, 16),
                                format_bytes(m.file_size_bytes.max(0) as u64),
                                m.download_status,
                                tag
                            )))
                        })
                        .collect();
                    let mut st = ListState::default();
                    st.select(Some(app.detail_media_sel.min(items.len().saturating_sub(1))));
                    f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
                }
            }
            ProfileTab::Avatars => {
                let items: Vec<ListItem> = app
                    .detail_avatars
                    .iter()
                    .map(|a| ListItem::new(format!("  {}", a.rsplit('/').next().unwrap_or(a))))
                    .collect();
                let mut st = ListState::default();
                if !items.is_empty() {
                    st.select(Some(app.detail_avatars_sel.min(items.len() - 1)));
                }
                f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
            }
            ProfileTab::Followers => {
                let items: Vec<ListItem> = match app.detail_rels_kind {
                    0 => app
                        .detail_rels
                        .followers
                        .iter()
                        .map(|u| ListItem::new(format!("  @{:<20} {}", u.username, u.full_name)))
                        .collect(),
                    1 => app
                        .detail_rels
                        .following
                        .iter()
                        .map(|u| ListItem::new(format!("  @{:<20} {}", u.username, u.full_name)))
                        .collect(),
                    _ => app
                        .detail_rels
                        .audits
                        .iter()
                        .map(|a| {
                            ListItem::new(format!(
                                "  {:<16} @{:<18} {}",
                                a.event_type,
                                a.username,
                                format_relative_time(Some(&a.timestamp))
                            ))
                        })
                        .collect(),
                };
                let mut st = ListState::default();
                if !items.is_empty() {
                    st.select(Some(app.detail_rels_sel.min(items.len() - 1)));
                }
                f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
            }
            ProfileTab::Comments => {
                let mut lines = Vec::new();
                let b = &app.detail_batch_comments;
                if b.running || b.total_posts > 0 {
                    lines.push(Line::from(Span::styled(
                        format!(
                            "  Batch Archive: {}/{} posts · {} comments {}",
                            b.processed_posts,
                            b.total_posts,
                            b.total_comments_collected,
                            if b.running { "(Running · [X] Cancel)" } else { "(Idle)" }
                        ),
                        Style::default().fg(app.palette.accent),
                    )));
                }
                lines.push(Line::from(Span::styled(
                    "  [s] Sync Post Shortcode   [A] Archive All Posts   [X] Cancel Batch",
                    app.palette.style_muted(),
                )));
                lines.push(Line::from(""));
                for c in app.detail_comments.iter().take(40) {
                    let del = if c.is_deleted { "[DELETED] " } else { "" };
                    lines.push(Line::from(format!(
                        "  @{}: {}{}",
                        c.author_username,
                        del,
                        c.text.replace('\n', " ")
                    )));
                }
                f.render_widget(Paragraph::new(lines).wrap(Wrap { trim: true }), inner);
            }
            ProfileTab::Reposts => {
                if app.detail_reposts.is_empty() {
                    f.render_widget(Paragraph::new(format!("\n  {}", tr(app.lang, Key::EmptyReposts))).style(app.palette.style_muted()), inner);
                } else {
                    let items: Vec<ListItem> = app
                        .detail_reposts
                        .iter()
                        .map(|r| {
                            ListItem::new(format!(
                                "  @{:<16} {:<12} [{}] {}",
                                r.original_author_username,
                                r.original_shortcode,
                                r.quick_source,
                                if r.is_vanished { "Removed" } else { "Live" }
                            ))
                        })
                        .collect();
                    let mut st = ListState::default();
                    st.select(Some(app.detail_reposts_sel.min(items.len().saturating_sub(1))));
                    f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
                }
            }
            ProfileTab::Timeline => {
                let lines: Vec<Line> = app
                    .detail_logs
                    .iter()
                    .take(40)
                    .map(|l| {
                        Line::from(format!(
                            "  {:>4}  {:<18} {} -> {}",
                            format_relative_time(Some(&l.timestamp)),
                            l.event_type,
                            l.old_value,
                            l.new_value
                        ))
                    })
                    .collect();
                f.render_widget(Paragraph::new(lines).wrap(Wrap { trim: true }), inner);
            }
            ProfileTab::Policies => {
                let rows = [
                    ("Monitoring Status", t.status.clone()),
                    ("Turbo Mode", on_off(t.turbo_mode).into()),
                    ("Check Interval", format!("{} seconds", t.check_interval_seconds)),
                    ("Session Policy", t.session_policy.clone()),
                    ("Cloud API Policy", t.api_gateway_policy.clone()),
                    ("Follower Pool Override", app.detail_pool.override_mode.clone()),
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
                st.select(Some(app.detail_policy_sel.min(items.len().saturating_sub(1))));
                f.render_stateful_widget(List::new(items).highlight_style(app.palette.style_selected()), inner, &mut st);
            }
        }
    }

    let hint = if bp == Breakpoint::Compact {
        "[Esc]Back [Tab]Section [R]Sync"
    } else {
        "[Esc] Back to Profiles   [←/→ / Tab] Switch Section   [Enter/Space] Edit   [d] Delete   [R] Refresh"
    };
    f.render_widget(Paragraph::new(Span::styled(hint, app.palette.style_muted())), chunks[2]);
}

fn render_shield(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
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

fn render_footer(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let hints = if bp == Breakpoint::Compact {
        match app.workspace {
            Workspace::Profiles => "[a]Add [Enter]Open [s]Sync [Tab]Next [?]",
            Workspace::Downloads => "[p]Pause [P]All [r]Retry [c]Clear [Tab] [?]",
            Workspace::Alerts => "[m]Read [M]All [g]Rules [Tab]Next [?]",
            Workspace::Gateway => "[a]Key [m]Mode [t]Test [Tab]Next [?]",
            Workspace::Shield => "[m]Mode [r]IP [t]Test [K]Kill [a]Proxy [?]",
            _ => "[1-0/Tab]Views [:]Jump [L]Lock [?] [q]",
        }
    } else {
        match app.workspace {
            Workspace::Profiles => "[a] Add  [Enter] Open  [c] Check  [s] Sync  [p] Pause  [t] Turbo  [/] Search  [f] Filter  [Ctrl+K] Jump  [?]",
            Workspace::Downloads => "[p] Pause/Resume  [P] All  [r] Retry  [x] Cancel  [c] Clear Done  [f] Filter  [+/-] Workers  [Ctrl+K] Jump  [?]",
            Workspace::Alerts => "[m] Read  [M] All Read  [u] Unread  [d] Delete  [C] Clear  [g] Rules Tree  [Ctrl+K] Jump  [?]",
            Workspace::Trackers => "[a] Add Tracker  [Space] Toggle  [d] Delete  [Ctrl+K] Jump  [?]",
            Workspace::Gateway => "[a] Add Key  [Space] Pause  [p] Plan  [z] Reset  [m] Mode  [u] URL  [t] Test  [S/C/P/O/A] Scopes  [?]",
            Workspace::Shield => "[m] Mode  [r] New IP  [t] Test  [K] Kill-Switch  [o] Auto-Rot  [y] Sticky  [b] Bridge  [e] Tor Src  [s] Media  [a] Add Proxy  [?]",
            Workspace::Account => "[s] Link Session  [x] Unlink  [p] Setup/Change PIN  [t] Timeout  [d] Disable PIN  [L] Lock Now  [?]",
            Workspace::Storage => "[z] Export ZIP  [m] Clean Profile  [l] Clean Logs  [c] Clear Cache  [o] Prune Orphans  [?]",
            Workspace::Backup => "[↑/↓] Choose Export or Restore Mode  [Enter] Execute  [Ctrl+K] Jump  [?]",
            Workspace::System => "[←/→] Settings / Logs / Daemon  [Enter] Edit  [f] Follow  [l] Level  [u] Updates  [d] Restart  [?]",
        }
    };
    let text = truncate_display(hints, area.width as usize);
    f.render_widget(Paragraph::new(Span::styled(text, app.palette.style_muted())), area);
}
