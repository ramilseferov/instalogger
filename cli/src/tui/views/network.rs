use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, ListState, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{
    loc, t_gateway_mode, t_gateway_status, t_proxy_status, t_shield_mode, t_tor_state, tr, Key,
};
use crate::output::table::truncate_display;
use crate::tui::app::App;
use crate::tui::layout::Breakpoint;
use crate::tui::widgets::progress_spans;

use super::scope_pill;

pub(super) fn render_gateway(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let l = app.lang;
    let gw = &app.gateway;
    let max_keys = if gw.max_keys > 0 { gw.max_keys } else { 20 };
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(true))
        .title(format!(
            " {} · {} · {}: {} · {}/{} {} ",
            tr(l, Key::NavGateway),
            if gw.is_operational {
                tr(l, Key::Ready)
            } else {
                tr(l, Key::Off)
            },
            tr(l, Key::ShieldMode),
            t_gateway_mode(l, &gw.mode),
            gw.keys.len(),
            max_keys,
            loc(l, "açar", "keys", "ключ.", "anahtar")
        ));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(6), Constraint::Min(4)])
        .split(inner);

    let pct = if gw.monthly_limit > 0 {
        ((gw.monthly_used as f64 / gw.monthly_limit as f64) * 100.0).min(100.0) as u8
    } else {
        0
    };
    let mut quota_line = vec![Span::styled(
        format!(" {}: ", tr(l, Key::GatewayQuota)),
        app.palette.style_muted(),
    )];
    quota_line.extend(progress_spans(
        &app.palette,
        pct,
        if bp == Breakpoint::Compact { 12 } else { 22 },
        false,
        0,
    ));
    quota_line.push(Span::styled(
        format!(
            " {} / {} ({})",
            gw.monthly_used, gw.monthly_limit, gw.usage_month
        ),
        app.palette.style_muted(),
    ));

    let scope_line = Line::from(vec![
        Span::styled(
            format!(" {}: ", tr(l, Key::GatewayScopes)),
            app.palette.style_muted(),
        ),
        scope_pill(
            &app.palette,
            loc(l, "[S]Hekayə", "[S]Stories", "[S]Истории", "[S]Hikaye"),
            gw.features.stories,
        ),
        Span::raw(" "),
        scope_pill(
            &app.palette,
            loc(l, "[C]Şərh", "[C]Comments", "[C]Комм.", "[C]Yorum"),
            gw.features.comments,
        ),
        Span::raw(" "),
        scope_pill(
            &app.palette,
            loc(l, "[P]Profil", "[P]Profiles", "[P]Профиль", "[P]Profil"),
            gw.features.profiles,
        ),
        Span::raw(" "),
        scope_pill(
            &app.palette,
            loc(l, "[O]Post", "[O]Posts", "[O]Посты", "[O]Gönderi"),
            gw.features.posts,
        ),
        Span::raw(" "),
        scope_pill(
            &app.palette,
            loc(l, "[A]Auditoriya", "[A]Audience", "[A]Аудит.", "[A]Kitle"),
            gw.features.audience,
        ),
    ]);

    let mut cov_spans = vec![Span::styled(
        format!(" {}: ", tr(l, Key::GatewayCoverage)),
        app.palette.style_muted(),
    )];
    let cov_items: [(&str, &str); 7] = [
        ("profiles", loc(l, "Prof", "Prof", "Проф", "Prof")),
        ("posts", loc(l, "Post", "Post", "Пост", "Post")),
        ("reels", "Reel"),
        ("stories", loc(l, "Hek", "Stor", "Ист", "Hik")),
        ("highlights", loc(l, "Önə", "High", "Акт", "Öne")),
        ("comments", loc(l, "Şərh", "Comm", "Ком", "Yor")),
        ("audience", loc(l, "Aud", "Aud", "Ауд", "Kit")),
    ];
    for (cap_key, short_lbl) in cov_items {
        let covered = gw
            .capability_coverage
            .get(cap_key)
            .is_some_and(|e| e.covered);
        let mark = if covered { "+" } else { "-" };
        cov_spans.push(Span::styled(
            format!("{}:{} ", short_lbl, mark),
            Style::default().fg(if covered {
                app.palette.success
            } else {
                app.palette.text_muted
            }),
        ));
    }
    let coverage_line = Line::from(cov_spans);

    let endpoint_val = if gw.base_url.trim().is_empty() {
        tr(l, Key::NotSet).to_string()
    } else {
        truncate_display(&gw.base_url, chunks[0].width.saturating_sub(14) as usize)
    };
    let endpoint_line = Line::from(vec![
        Span::styled(
            format!(" {}: ", tr(l, Key::GatewayEndpoint)),
            app.palette.style_muted(),
        ),
        Span::styled(
            endpoint_val,
            if gw.base_url.trim().is_empty() {
                app.palette.style_muted()
            } else {
                Style::default().fg(app.palette.text_primary)
            },
        ),
    ]);
    let test_line = if let Some(ref rep) = app.gateway_last_test {
        let prov = rep.provider.as_deref().unwrap_or("API");
        let z = if rep.zero_credit {
            loc(l, " · 0-kr", " · 0-cr", " · 0-кр", " · 0-kr")
        } else {
            ""
        };
        Line::from(Span::styled(
            format!(
                " {}: {} [{}] (HTTP {} · {} ms{})",
                tr(l, Key::GatewayLastTest),
                if rep.ok { "OK" } else { tr(l, Key::Failed) },
                prov,
                rep.http_code,
                rep.latency_ms,
                z
            ),
            Style::default().fg(if rep.ok {
                app.palette.success
            } else {
                app.palette.warning
            }),
        ))
    } else {
        Line::from(Span::styled(
            format!(" {}", tr(l, Key::GatewayTestHint)),
            app.palette.style_muted(),
        ))
    };

    f.render_widget(
        Paragraph::new(vec![
            Line::from(quota_line),
            scope_line,
            coverage_line,
            endpoint_line,
            test_line,
        ]),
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

    let rem_word = loc(l, "qalıq", "rem", "ост", "kal");
    let day_word = loc(l, "gün", "day", "день", "gün");
    let items: Vec<ListItem> = gw
        .keys
        .iter()
        .map(|k| {
            // Calm amber for quota/daily-cap/cooldown/paused; red strictly for invalid key.
            let col = if k.status == "invalid_key" {
                app.palette.danger
            } else if k.is_daily_limit_reached
                || matches!(
                    k.status.as_str(),
                    "paused" | "quota_exceeded" | "daily_limit" | "cooldown"
                )
            {
                app.palette.warning
            } else if k.status == "active" {
                app.palette.success
            } else {
                app.palette.text_muted
            };
            let prov_lbl = crate::commands::gateway::provider_short_name(&k.provider);
            let unit = if k.credits_unit.is_empty() {
                "calls"
            } else {
                k.credits_unit.as_str()
            };
            let k_pct = if k.monthly_limit > 0 {
                ((k.monthly_used as f64 / k.monthly_limit as f64) * 100.0).min(100.0) as u8
            } else {
                0
            };
            let prio_tag = if k.priority > 0 {
                format!(" P{}", k.priority)
            } else {
                String::new()
            };
            let rem_tag = k
                .remote_remaining
                .map(|r| {
                    format!(
                        " · {} {}",
                        rem_word,
                        crate::commands::gateway::format_quota_amount(r, unit)
                    )
                })
                .unwrap_or_default();
            let daily_tag = if k.daily_limit > 0 {
                format!(" · {}:{}/{}", day_word, k.daily_used, k.daily_limit)
            } else {
                String::new()
            };
            let status_txt = t_gateway_status(l, &k.status, k.is_daily_limit_reached);
            let mut l2 = vec![Span::raw("   ")];
            l2.extend(progress_spans(&app.palette, k_pct, 10, false, 0));
            l2.push(Span::styled(
                format!(
                    " {}/{}{}{} · {} · {}ms",
                    crate::commands::gateway::format_quota_amount(k.monthly_used, unit),
                    crate::commands::gateway::format_quota_amount(k.monthly_limit, unit),
                    rem_tag,
                    daily_tag,
                    status_txt,
                    k.last_latency_ms
                ),
                app.palette.style_muted(),
            ));
            ListItem::new(vec![
                Line::from(vec![
                    Span::styled("● ", Style::default().fg(col)),
                    Span::styled(format!("[{}] ", prov_lbl), app.palette.style_accent()),
                    Span::styled(
                        format!("{} ", k.label),
                        Style::default()
                            .fg(app.palette.text_primary)
                            .add_modifier(Modifier::BOLD),
                    ),
                    Span::styled(
                        format!("{} ({}){}", k.key_masked, k.plan, prio_tag),
                        app.palette.style_muted(),
                    ),
                ]),
                Line::from(l2),
            ])
        })
        .collect();

    let mut st = ListState::default();
    st.select(Some(
        app.gateway_selected.min(items.len().saturating_sub(1)),
    ));
    f.render_stateful_widget(
        List::new(items).highlight_style(app.palette.style_selected()),
        chunks[1],
        &mut st,
    );
}

pub(super) fn render_shield(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let l = app.lang;
    let st = &app.shield;
    let has_err = st
        .tor
        .error_message
        .as_deref()
        .is_some_and(|e| !e.trim().is_empty());
    let missing_embedded_tor =
        !st.tor_binary_installed && st.config.tor_engine_source == "embedded";
    let show_extra_line = has_err || missing_embedded_tor;
    let hero_h = if bp == Breakpoint::Compact {
        if show_extra_line { 8 } else { 7 }
    } else if show_extra_line {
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
        format!(
            "{} {}:{}",
            loc(l, "xarici", "external", "внешний", "harici"),
            st.config.external_tor_host,
            st.config.external_tor_port
        )
    } else {
        loc(l, "daxili", "embedded", "встроенный", "gömülü").to_string()
    };
    let bin_badge = |name: &str, ok: bool| -> Span<'static> {
        let sym = if ok { "✓" } else { "✕" };
        Span::styled(
            format!("{}{} ", name, sym),
            Style::default().fg(if ok {
                app.palette.success
            } else {
                app.palette.warning
            }),
        )
    };

    let mut hero_lines = vec![
        Line::from(vec![
            Span::styled(
                format!(" {} ", status_lbl),
                Style::default()
                    .fg(status_color)
                    .add_modifier(Modifier::BOLD),
            ),
            Span::styled(" · ", app.palette.style_muted()),
            Span::styled(
                format!(
                    "{}: {}",
                    tr(l, Key::ShieldMode),
                    t_shield_mode(l, &st.config.mode)
                ),
                app.palette.style_accent(),
            ),
            Span::styled(" · ", app.palette.style_muted()),
            Span::styled(
                if st.active_route_label.is_empty() {
                    tr(l, Key::ShieldDirect).to_string()
                } else {
                    st.active_route_label.clone()
                },
                Style::default().fg(app.palette.text_primary),
            ),
        ]),
        Line::from(vec![
            Span::styled(
                format!(" {}: ", tr(l, Key::ShieldExit)),
                app.palette.style_muted(),
            ),
            Span::styled(
                if exit_cc.is_empty() {
                    exit_ip.to_string()
                } else {
                    format!("{} ({})", exit_ip, exit_cc)
                },
                Style::default()
                    .fg(app.palette.text_primary)
                    .add_modifier(Modifier::BOLD),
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
            Span::styled(
                format!(" {}: ", tr(l, Key::ShieldTor)),
                app.palette.style_muted(),
            ),
            Span::styled(
                format!(
                    "{} ({}% · {} · {}: {}{})  ",
                    t_tor_state(l, &st.tor.state),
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
            Span::styled(
                format!("{}: ", tr(l, Key::ShieldBinaries)),
                app.palette.style_muted(),
            ),
            bin_badge("tor", st.tor_binary_installed),
            bin_badge("snowflake", st.snowflake_installed),
            bin_badge("obfs4", st.obfs4_installed),
        ]),
        Line::from(vec![
            Span::styled(
                format!(" {}: ", tr(l, Key::ShieldRouting)),
                app.palette.style_muted(),
            ),
            scope_pill(&app.palette, "[A]API", st.config.routing_scope.instagram_api),
            Span::raw(" "),
            scope_pill(&app.palette, "[W]Web", st.config.routing_scope.webview),
            Span::raw(" "),
            scope_pill(
                &app.palette,
                if st.config.routing_scope.media_downloads {
                    loc(
                        l,
                        "[s]Media:Qalxan",
                        "[s]Media:Shield",
                        "[s]Медиа:Щит",
                        "[s]Medya:Kalkan",
                    )
                } else {
                    loc(
                        l,
                        "[s]Media:Birbaşa",
                        "[s]Media:Direct",
                        "[s]Медиа:Прямо",
                        "[s]Medya:Direkt",
                    )
                },
                st.config.routing_scope.media_downloads,
            ),
            Span::raw(" "),
            scope_pill(
                &app.palette,
                loc(
                    l,
                    "[G]Bulud API",
                    "[G]Gateway",
                    "[G]Шлюз",
                    "[G]Bulut API",
                ),
                st.config.routing_scope.gateway_and_updates,
            ),
        ]),
        Line::from(vec![
            Span::styled(" ", app.palette.style_muted()),
            scope_pill(
                &app.palette,
                &format!("[K]{}", tr(l, Key::ShieldKillSwitch)),
                st.config.kill_switch_enabled,
            ),
            Span::raw("  "),
            scope_pill(
                &app.palette,
                &format!("[o]{}", tr(l, Key::ShieldAutoRotate)),
                st.config.auto_rotate_on_rate_limit,
            ),
            Span::raw("  "),
            scope_pill(
                &app.palette,
                &format!("[y]{}", tr(l, Key::ShieldSticky)),
                st.config.sticky_session_protection,
            ),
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
                Style::default()
                    .fg(app.palette.danger)
                    .add_modifier(Modifier::BOLD),
            )));
        }
    } else if missing_embedded_tor {
        let missing_hint = loc(
            l,
            " ! Tor faylı tapılmadı: 'instalogger net tor setup' işlədin və ya Xarici Tor üçün [e]/[E] basın",
            " ! Tor binary missing: run 'instalogger net tor setup' or press [e]/[E] for External Tor",
            " ! Бинарник Tor не найден: выполните 'instalogger net tor setup' или нажмите [e]/[E] для внешнего Tor",
            " ! Tor ikilisi eksik: 'instalogger net tor setup' çalıştırın veya Harici Tor için [e]/[E] basın",
        );
        hero_lines.push(Line::from(Span::styled(
            truncate_display(missing_hint, chunks[0].width.saturating_sub(4) as usize),
            Style::default().fg(app.palette.warning),
        )));
    }

    let hero = Paragraph::new(hero_lines)
        .block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(app.palette.style_border(true))
                .title(format!(
                    " {} · [m] {}  [r] IP  [t] {}  [x] Tor  [E] {} ",
                    tr(l, Key::NavShield),
                    tr(l, Key::ShieldMode),
                    loc(l, "Test", "Test", "Тест", "Test"),
                    loc(l, "XariciTor", "ExtTor", "ВнешнTor", "HariciTor")
                )),
        )
        .wrap(Wrap { trim: true });
    f.render_widget(hero, chunks[0]);

    let pool_block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(false))
        .title(format!(
            " {} ({} {} / {} {}) · [a] +  [Space] +/-  [Enter] {}  [T] {}  [d] - ",
            tr(l, Key::ShieldProxyPool),
            st.healthy_proxy_count,
            tr(l, Key::ShieldHealthy),
            st.proxies.len(),
            tr(l, Key::ShieldTotal),
            loc(l, "Test", "Test", "Тест", "Test"),
            loc(l, "Hamısı", "Test All", "Тест всех", "Tümü")
        ));
    let pool_inner = pool_block.inner(chunks[1]);
    f.render_widget(pool_block, chunks[1]);

    if st.proxies.is_empty() {
        f.render_widget(
            Paragraph::new(format!(" {}", tr(l, Key::ShieldEmptyProxies)))
                .style(app.palette.style_muted())
                .wrap(Wrap { trim: true }),
            pool_inner,
        );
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
                        Style::default()
                            .fg(app.palette.text_primary)
                            .add_modifier(Modifier::BOLD),
                    ),
                    Span::styled(
                        format!("[{:<8}] ", t_proxy_status(l, p.enabled, &p.status)),
                        Style::default().fg(badge_col),
                    ),
                    Span::styled(format!("{:<7} {}", lat, exit), app.palette.style_muted()),
                ]))
            })
            .collect();
        let mut state = ListState::default();
        state.select(Some(
            app.shield_selected.min(items.len().saturating_sub(1)),
        ));
        f.render_stateful_widget(
            List::new(items).highlight_style(app.palette.style_selected()),
            pool_inner,
            &mut state,
        );
    }
}
