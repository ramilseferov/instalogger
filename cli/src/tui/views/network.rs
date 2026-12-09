use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, ListState, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{tr, Key};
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
            " {} · {} · {}: {} · {}/{} keys ",
            tr(l, Key::NavGateway),
            if gw.is_operational { tr(l, Key::Ready) } else { tr(l, Key::Off) },
            tr(l, Key::ShieldMode),
            gw.mode,
            gw.keys.len(),
            max_keys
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

    let mut cov_spans = vec![Span::styled(
        format!(" {}: ", tr(l, Key::GatewayCoverage)),
        app.palette.style_muted(),
    )];
    for (cap_key, short_lbl) in [
        ("profiles", "Prof"),
        ("posts", "Post"),
        ("reels", "Reel"),
        ("stories", "Stor"),
        ("highlights", "High"),
        ("comments", "Comm"),
        ("audience", "Aud"),
    ] {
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

    let endpoint_line = Line::from(vec![
        Span::styled(format!(" {}: ", tr(l, Key::GatewayEndpoint)), app.palette.style_muted()),
        Span::styled(
            truncate_display(&gw.base_url, chunks[0].width.saturating_sub(14) as usize),
            Style::default().fg(app.palette.text_primary),
        ),
    ]);
    let test_line = if let Some(ref rep) = app.gateway_last_test {
        let prov = rep.provider.as_deref().unwrap_or("API");
        let z = if rep.zero_credit { " · 0-cr" } else { "" };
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
                app.palette.danger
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

    let items: Vec<ListItem> = gw
        .keys
        .iter()
        .map(|k| {
            let col = match k.status.as_str() {
                "active" => app.palette.success,
                "paused" => app.palette.warning,
                _ => app.palette.danger,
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
                        " · rem {}",
                        crate::commands::gateway::format_quota_amount(r, unit)
                    )
                })
                .unwrap_or_default();
            let mut l2 = vec![Span::raw("   ")];
            l2.extend(progress_spans(&app.palette, k_pct, 10, false, 0));
            l2.push(Span::styled(
                format!(
                    " {}/{}{} · {} · {}ms",
                    crate::commands::gateway::format_quota_amount(k.monthly_used, unit),
                    crate::commands::gateway::format_quota_amount(k.monthly_limit, unit),
                    rem_tag,
                    k.status,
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
    st.select(Some(app.gateway_selected.min(items.len().saturating_sub(1))));
    f.render_stateful_widget(
        List::new(items).highlight_style(app.palette.style_selected()),
        chunks[1],
        &mut st,
    );
}

pub(super) fn render_shield(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let l = app.lang;
    let st = &app.shield;
    let has_err = st.tor.error_message.as_deref().is_some_and(|e| !e.trim().is_empty());
    let missing_embedded_tor = !st.tor_binary_installed && st.config.tor_engine_source == "embedded";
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
                if st.config.routing_scope.media_downloads {
                    "[s]Media:Shield"
                } else {
                    "[s]Media:Direct"
                },
                st.config.routing_scope.media_downloads,
            ),
            Span::raw(" "),
            scope_pill(&app.palette, "[G]Gateway", st.config.routing_scope.gateway_and_updates),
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
                Style::default().fg(app.palette.danger).add_modifier(Modifier::BOLD),
            )));
        }
    } else if missing_embedded_tor {
        hero_lines.push(Line::from(Span::styled(
            truncate_display(
                " ! Tor binary missing: run 'instalogger net tor setup' or press [e]/[E] for External Tor",
                chunks[0].width.saturating_sub(4) as usize,
            ),
            Style::default().fg(app.palette.warning),
        )));
    }

    let hero = Paragraph::new(hero_lines)
        .block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(app.palette.style_border(true))
                .title(format!(
                    " {} · [m] {}  [r] IP  [t] Test  [x] Tor  [E] ExtTor ",
                    tr(l, Key::NavShield),
                    tr(l, Key::ShieldMode)
                )),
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
