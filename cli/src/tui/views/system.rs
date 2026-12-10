use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, ListState, Padding, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{loc, t_shield_mode, t_tor_state, tr, Key};
use crate::output::human_provider_name;
use crate::output::table::truncate_display;
use crate::tui::app::{App, SystemTab};

use super::on_off;

pub(super) fn render_system(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(2), Constraint::Min(6)])
        .split(area);

    let tabs = [
        (SystemTab::Settings, tr(l, Key::SysTabSettings)),
        (SystemTab::Logs, tr(l, Key::SysTabLogs)),
        (SystemTab::Daemon, tr(l, Key::SysTabDaemon)),
    ];
    let mut tab_spans = Vec::new();
    for (tab, label) in tabs {
        let style = if app.system_tab == tab {
            p.style_selected()
        } else {
            p.style_muted()
        };
        tab_spans.push(Span::styled(format!(" {} ", label), style));
        tab_spans.push(Span::raw(" "));
    }
    tab_spans.push(Span::styled("  [←/→]", p.style_muted()));

    f.render_widget(
        Paragraph::new(Line::from(tab_spans)).block(
            Block::default()
                .borders(Borders::BOTTOM)
                .border_style(p.style_border(false)),
        ),
        chunks[0],
    );

    match app.system_tab {
        SystemTab::Settings => render_settings_tab(f, chunks[1], app),
        SystemTab::Logs => render_logs_tab(f, chunks[1], app),
        SystemTab::Daemon => render_daemon_tab(f, chunks[1], app),
    }
}

fn render_settings_tab(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;
    let s = &app.settings;

    let limit_fmt = |v: i64| -> String {
        if v <= 0 {
            loc(l, "Limitsiz", "Unlimited", "Без лимита", "Sınırsız").into()
        } else {
            v.to_string()
        }
    };
    let secret_fmt = |val: &str| -> String {
        if val.trim().is_empty() {
            tr(l, Key::NotSet).into()
        } else {
            tr(l, Key::Configured).into()
        }
    };

    let rows: [(&str, String); 24] = [
        (tr(l, Key::SetSpeedPreset), s.archiver_speed_preset.clone()),
        (tr(l, Key::SetDownloadWorkers), s.download_workers.to_string()),
        (tr(l, Key::SetMaxPostsLimit), limit_fmt(s.max_posts_sync_limit)),
        (tr(l, Key::SetAutoDownload), on_off(l, s.auto_download_media).into()),
        (tr(l, Key::SetVideoQuality), s.yt_dlp_quality.clone()),
        (
            tr(l, Key::SetVideoEngine),
            format!(
                "{} ({})",
                on_off(l, s.yt_dlp_enabled),
                if s.yt_dlp_available { "yt-dlp ✓" } else { "yt-dlp ✕" }
            ),
        ),
        (tr(l, Key::SetCommentConcurrency), s.comment_archive_concurrency.to_string()),
        (tr(l, Key::SetCommentMaxPerPost), limit_fmt(s.comment_archive_max_per_post)),
        (tr(l, Key::SetFollowerPool), s.pool_mode.clone()),
        (tr(l, Key::SetPoolDigest), format!("{} min", s.pool_digest_minutes)),
        (tr(l, Key::SetPoolCooldown), format!("{} min", s.pool_cooldown_minutes)),
        (tr(l, Key::SetAntiFlicker), on_off(l, s.pool_anti_flicker).into()),
        (tr(l, Key::SetCompletenessGuard), on_off(l, s.list_completeness_guard).into()),
        (tr(l, Key::SetRepostsTracking), on_off(l, s.reposts_enabled).into()),
        (tr(l, Key::SetCacheReposts), on_off(l, s.reposts_cache_on_open).into()),
        (tr(l, Key::SetLogMaxEntries), limit_fmt(s.log_max_entries)),
        (tr(l, Key::SetLogMinLevel), s.log_min_level.clone()),
        (tr(l, Key::SetTermuxAlerts), on_off(l, s.enable_termux_api).into()),
        (tr(l, Key::SetTelegramToken), secret_fmt(&s.telegram_bot_token)),
        (
            tr(l, Key::SetTelegramChatId),
            if s.telegram_chat_id.trim().is_empty() {
                tr(l, Key::NotSet).into()
            } else {
                s.telegram_chat_id.clone()
            },
        ),
        (tr(l, Key::SetLanguage), app.lang.code().to_uppercase()),
        (tr(l, Key::SetTheme), app.cfg.theme.as_str().into()),
        (
            tr(l, Key::SetExportDir),
            if app.cfg.default_export_dir.trim().is_empty() {
                loc(
                    l,
                    "./ (cari qovluq)",
                    "./ (current dir)",
                    "./ (текущая папка)",
                    "./ (mevcut klasör)",
                )
                .into()
            } else {
                app.cfg.default_export_dir.clone()
            },
        ),
        (tr(l, Key::SetAskExportPath), on_off(l, app.cfg.ask_export_path).into()),
    ];

    let items: Vec<ListItem> = rows
        .iter()
        .map(|(label, val)| {
            ListItem::new(Line::from(vec![
                Span::styled(format!(" {:<32}", truncate_display(label, 31)), p.style_muted()),
                Span::styled(val.clone(), Style::default().fg(p.text_primary)),
            ]))
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.settings_selected.min(items.len() - 1)));
    f.render_stateful_widget(
        List::new(items)
            .block(
                Block::default()
                    .borders(Borders::ALL)
                    .border_style(p.style_border(true))
                    .title(format!(
                        " {} · [Enter/Space] {} ",
                        tr(l, Key::SysTabSettings),
                        loc(l, "Düzəliş", "Edit", "Изменить", "Düzenle")
                    )),
            )
            .highlight_style(p.style_selected()),
        area,
        &mut state,
    );
}

fn render_logs_tab(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(4), Constraint::Min(5)])
        .split(area);

    let session_ok = app.settings.has_session_cookie;
    let gw_ok = app.gateway.is_operational;
    let shield_lbl = if app.shield.kill_switch_blocking {
        tr(l, Key::ShieldBlocked).to_string()
    } else if app.shield.config.mode == "tor" {
        format!("TOR ({})", t_tor_state(l, &app.shield.tor.state))
    } else {
        t_shield_mode(l, &app.shield.config.mode).to_string()
    };

    let lvl_lbl = app.logs_level.as_deref().unwrap_or(tr(l, Key::All));
    let cat_lbl = if app.logs_network_only {
        tr(l, Key::LogsCategoryNetwork)
    } else {
        tr(l, Key::LogsCategoryAll)
    };
    let prob_lbl = if app.logs_problems_only {
        format!(" · [w] {}", tr(l, Key::LogsProblemsOnly))
    } else {
        String::new()
    };
    let search_lbl = if app.logs_search.is_empty() {
        String::new()
    } else {
        format!(" · /\"{}\"", app.logs_search)
    };

    let header_lines = vec![
        Line::from(vec![
            Span::styled(format!(" {}: ", tr(l, Key::LogsDiagSession)), p.style_muted()),
            Span::styled(
                if session_ok { tr(l, Key::Connected) } else { tr(l, Key::NotLinked) },
                Style::default().fg(if session_ok { p.success } else { p.warning }),
            ),
            Span::styled(format!("   {}: ", tr(l, Key::LogsDiagGateway)), p.style_muted()),
            Span::styled(
                if gw_ok { tr(l, Key::Ready) } else { tr(l, Key::Off) },
                Style::default().fg(if gw_ok { p.success } else { p.text_muted }),
            ),
            Span::styled(format!("   {}: ", tr(l, Key::LogsDiagShield)), p.style_muted()),
            Span::styled(
                shield_lbl,
                Style::default().fg(if app.shield.kill_switch_blocking {
                    p.danger
                } else if app.shield.config.mode == "direct" {
                    p.text_muted
                } else {
                    p.success
                }),
            ),
        ]),
        Line::from(vec![
            Span::styled(
                format!(
                    " [l] {}: {}  ·  [n] {}  ·  [f] {}: {}{}{}  ·  {}: {}",
                    tr(l, Key::LogsLevel),
                    lvl_lbl,
                    cat_lbl,
                    tr(l, Key::LogsFollow),
                    on_off(l, app.logs_follow),
                    prob_lbl,
                    search_lbl,
                    tr(l, Key::LogsEntries),
                    app.logs.len()
                ),
                p.style_muted(),
            ),
        ]),
    ];

    f.render_widget(
        Paragraph::new(header_lines).block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(p.style_border(false)),
        ),
        chunks[0],
    );

    let list_block = Block::default()
        .borders(Borders::ALL)
        .border_style(p.style_border(true))
        .title(format!(
            " {} · [/] {}  [Enter] {}  [e] {}  [C] {} ",
            tr(l, Key::SysTabLogs),
            tr(l, Key::Search),
            loc(l, "Bax", "Inspect", "Детали", "İncele"),
            loc(l, "İxrac", "Export", "Экспорт", "Dışa Aktar"),
            loc(l, "Təmizlə", "Clear", "Очистить", "Temizle")
        ));

    if app.logs.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::EmptyLogs)))
                .style(p.style_muted())
                .block(list_block),
            chunks[1],
        );
        return;
    }

    let max_msg = chunks[1].width.saturating_sub(34) as usize;
    let items: Vec<ListItem> = app
        .logs
        .iter()
        .map(|entry| {
            let lvl_color = match entry.level.as_str() {
                "E" | "ERROR" => p.danger,
                "W" | "WARN" => p.warning,
                "I" | "INFO" => p.accent,
                _ => p.text_muted,
            };
            let ts = entry.timestamp.get(11..19).unwrap_or(&entry.timestamp);
            ListItem::new(Line::from(vec![
                Span::styled(format!(" {} ", ts), p.style_muted()),
                Span::styled(
                    format!("[{}] ", entry.level),
                    Style::default().fg(lvl_color).add_modifier(Modifier::BOLD),
                ),
                Span::styled(format!("{:<14} ", truncate_display(&entry.tag, 14)), p.style_accent()),
                Span::styled(
                    truncate_display(&entry.message.replace('\n', " "), max_msg),
                    Style::default().fg(p.text_primary),
                ),
            ]))
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.logs_selected.min(items.len() - 1)));
    f.render_stateful_widget(
        List::new(items)
            .block(list_block)
            .highlight_style(p.style_selected()),
        chunks[1],
        &mut state,
    );
}

fn render_daemon_tab(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(7), Constraint::Min(6)])
        .split(area);

    let mut svc_lines = vec![
        Line::from(vec![
            Span::styled(format!("{}: ", tr(l, Key::DaemonAddress)), p.style_muted()),
            Span::styled(app.api.base_url().to_string(), Style::default().fg(p.text_primary)),
            Span::styled(format!("   v{}", app.service_version), p.style_accent()),
        ]),
        Line::from(Span::styled(
            loc(
                l,
                "[u] Yeniləmələri Yoxla   [r] Mühərrik Gözləmələrini Sıfırla   [d] Xidməti Yenidən Başlat",
                "[u] Check Updates   [r] Reset Engine Cooldowns   [d] Restart Service",
                "[u] Проверить обновления   [r] Сбросить паузы движков   [d] Перезапустить службу",
                "[u] Güncellemeleri Kontrol Et   [r] Motor Beklemelerini Sıfırla   [d] Servisi Yeniden Başlat",
            ),
            p.style_accent(),
        )),
    ];

    if let Some(ref info) = app.update_info {
        let upd_style = if info.update_available {
            Style::default().fg(p.warning).add_modifier(Modifier::BOLD)
        } else {
            Style::default().fg(p.success)
        };
        svc_lines.push(Line::from(""));
        svc_lines.push(Line::from(vec![
            Span::styled(format!("{}: ", tr(l, Key::DaemonReleaseTitle)), p.style_muted()),
            Span::styled(
                format!(
                    "{} -> {} ({})",
                    info.current_version,
                    info.latest_tag,
                    if info.update_available {
                        loc(l, "Yeniləmə mövcuddur", "Update available", "Доступно обновление", "Güncelleme mevcut")
                    } else {
                        loc(l, "Ən son versiyadır", "Up to date", "Актуальная версия", "Güncel")
                    }
                ),
                upd_style,
            ),
        ]));
    }

    f.render_widget(
        Paragraph::new(svc_lines)
            .block(
                Block::default()
                    .borders(Borders::ALL)
                    .border_style(p.style_border(true))
                    .padding(Padding::new(1, 1, 0, 0))
                    .title(format!(" {} ", tr(l, Key::DaemonServiceTitle))),
            )
            .wrap(Wrap { trim: true }),
        chunks[0],
    );

    let eng_block = Block::default()
        .borders(Borders::ALL)
        .border_style(p.style_border(false))
        .title(format!(" {} ({}) ", tr(l, Key::DaemonEnginesTitle), app.providers.len()));

    if app.providers.is_empty() {
        f.render_widget(
            Paragraph::new(format!(
                "\n  {}",
                loc(
                    l,
                    "Hələ mühərrik sağlamlığı telemetriyası yoxdur.",
                    "No engine health telemetry yet.",
                    "Телеметрия движков пока отсутствует.",
                    "Henüz motor sağlık telemetrisi yok.",
                )
            ))
                .style(p.style_muted())
                .block(eng_block),
            chunks[1],
        );
        return;
    }

    let items: Vec<ListItem> = app
        .providers
        .iter()
        .map(|prov| {
            let st_color = match prov.status.as_str() {
                "healthy" => p.success,
                "cooldown" | "degraded" => p.warning,
                _ => p.danger,
            };
            let err = prov
                .last_error
                .as_deref()
                .filter(|e| !e.trim().is_empty())
                .map(|e| format!(" · {}", truncate_display(e, 36)))
                .unwrap_or_default();
            ListItem::new(Line::from(vec![
                Span::styled(
                    format!(" {:<18} ", truncate_display(human_provider_name(&prov.provider_id), 18)),
                    Style::default().fg(p.text_primary),
                ),
                Span::styled(
                    format!("{:<10} ", prov.status),
                    Style::default().fg(st_color).add_modifier(Modifier::BOLD),
                ),
                Span::styled(
                    format!("ok:{} fail:{}{}", prov.success_count, prov.failure_count, err),
                    p.style_muted(),
                ),
            ]))
        })
        .collect();

    f.render_widget(List::new(items).block(eng_block), chunks[1]);
}
