use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{
    loc, t_capability, t_download_status, t_gateway_mode, t_gateway_status, t_proxy_status,
    t_shield_mode, t_target_status, t_tor_state, tr, Key,
};
use crate::output::table::truncate_display;
use crate::output::{
    format_bytes, format_count, format_relative_time, format_speed, human_provider_name,
};
use crate::tui::app::{App, SystemTab, Workspace};

use super::on_off;

pub(super) fn render_inspector(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let block = Block::default()
        .borders(Borders::ALL)
        .border_style(app.palette.style_border(false))
        .title(format!(" {} ", tr(l, Key::InspectorTitle)));
    let inner = block.inner(area);
    f.render_widget(block, area);

    let lines = match app.workspace {
        Workspace::Profiles => {
            if let Some(t) = app.filtered_targets().get(app.targets_selected) {
                vec![
                    Line::from(Span::styled(
                        format!("@{}", t.username),
                        app.palette.style_accent(),
                    )),
                    Line::from(Span::styled(t.full_name.clone(), app.palette.style_muted())),
                    Line::from(""),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::LblFollowers),
                        format_count(t.followers_count)
                    )),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::LblFollowing),
                        format_count(t.following_count)
                    )),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::LblPosts),
                        format_count(t.media_count)
                    )),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::Status),
                        t_target_status(l, &t.status)
                    )),
                    Line::from(format!(
                        "{}: {}s",
                        tr(l, Key::LblInterval),
                        t.check_interval_seconds
                    )),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::LblSessionPolicy),
                        t.session_policy
                    )),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::LblGatewayPolicy),
                        t.api_gateway_policy
                    )),
                    Line::from(""),
                    Line::from(Span::styled(
                        loc(
                            l,
                            "[Enter] Profil · [v] Kart · [c] [s] [p] [t] [d]",
                            "[Enter] Profile · [v] Card · [c] [s] [p] [t] [d]",
                            "[Enter] Профиль · [v] Карта · [c] [s] [p] [t] [d]",
                            "[Enter] Profil · [v] Kart · [c] [s] [p] [t] [d]",
                        ),
                        app.palette.style_muted(),
                    )),
                ]
            } else {
                vec![Line::from(Span::styled(
                    tr(l, Key::InspectorNoSelection),
                    app.palette.style_muted(),
                ))]
            }
        }
        Workspace::Downloads => {
            if let Some(d) = app.filtered_downloads().get(app.downloads_selected) {
                vec![
                    Line::from(Span::styled(
                        format!("@{}", d.username),
                        app.palette.style_accent(),
                    )),
                    Line::from(format!("{} ({})", d.shortcode, d.media_type)),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::Status),
                        t_download_status(l, &d.status)
                    )),
                    Line::from(format!("{}: {}%", tr(l, Key::Downloading), d.progress)),
                    Line::from(format!("{}: {}", tr(l, Key::Speed), format_speed(d.speed_bps))),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::TotalSize),
                        format_bytes(d.file_size_bytes.max(0) as u64)
                    )),
                    Line::from(format!(
                        "{}: {}",
                        loc(l, "Mühərrik", "Engine", "Движок", "Motor"),
                        d.provider
                            .as_deref()
                            .map(human_provider_name)
                            .unwrap_or("-")
                    )),
                    Line::from(""),
                    Line::from(Span::styled(
                        d.error.clone().unwrap_or_default(),
                        Style::default().fg(app.palette.danger),
                    )),
                ]
            } else {
                vec![Line::from(Span::styled(
                    tr(l, Key::EmptyDownloads),
                    app.palette.style_muted(),
                ))]
            }
        }
        Workspace::Alerts => {
            if app.notif_rules_mode {
                if let Some(r) = app.notif_rules.get(app.rules_selected) {
                    vec![
                        Line::from(Span::styled(
                            format!("{} {}", tr(l, Key::AlertsRulesTitle), r.scope_key),
                            app.palette.style_accent(),
                        )),
                        Line::from(format!("{}: {}", tr(l, Key::Status), on_off(l, r.enabled))),
                        Line::from(format!(
                            "{}: {}",
                            tr(l, Key::LblPrivacy),
                            on_off(l, r.privacy_change)
                        )),
                        Line::from(format!(
                            "Bio/Avatar: {} / {}",
                            on_off(l, r.bio_change),
                            on_off(l, r.avatar_change)
                        )),
                        Line::from(format!(
                            "{}: {} ({})",
                            tr(l, Key::LblPosts),
                            on_off(l, r.post_count_change),
                            on_off(l, r.post_vanished)
                        )),
                        Line::from(format!(
                            "{}: {}",
                            loc(l, "Hekayələr", "Stories", "Истории", "Hikayeler"),
                            on_off(l, r.story_added)
                        )),
                        Line::from(format!(
                            "{}: {} / {}",
                            tr(l, Key::LblFollowers),
                            on_off(l, r.followers_change),
                            on_off(l, r.following_change)
                        )),
                        Line::from(format!(
                            "{}: {} - {}",
                            loc(l, "Səssiz", "Quiet", "Тихие", "Sessiz"),
                            r.quiet_start.as_deref().unwrap_or("—"),
                            r.quiet_end.as_deref().unwrap_or("—")
                        )),
                    ]
                } else {
                    vec![Line::from(Span::styled(
                        tr(l, Key::InspectorNoSelection),
                        app.palette.style_muted(),
                    ))]
                }
            } else if let Some(n) = app.filtered_notifications().get(app.notif_selected) {
                let mut v = vec![
                    Line::from(Span::styled(
                        format!("@{}", n.username),
                        app.palette.style_accent(),
                    )),
                    Line::from(format!(
                        "{} · {}",
                        n.event_type,
                        format_relative_time(Some(&n.timestamp))
                    )),
                    Line::from(""),
                    Line::from(Span::styled(
                        n.title.clone(),
                        Style::default()
                            .fg(app.palette.text_primary)
                            .add_modifier(Modifier::BOLD),
                    )),
                    Line::from(n.body.clone()),
                ];
                if let Some(ref mt) = n.media_type {
                    if !mt.is_empty() {
                        v.push(Line::from(""));
                        v.push(Line::from(Span::styled(
                            format!(
                                "{}: {}",
                                tr(l, Key::TabMedia),
                                mt.to_uppercase()
                            ),
                            Style::default().fg(app.palette.accent),
                        )));
                    }
                }
                if let Some(ref rid) = n.ref_id {
                    if !rid.is_empty() {
                        v.push(Line::from(Span::styled(
                            format!("Ref: {}", rid),
                            app.palette.style_muted(),
                        )));
                    }
                }
                v.push(Line::from(""));
                v.push(Line::from(Span::styled(
                    loc(
                        l,
                        "[Enter] Media / profili aç · [m] Oxunub",
                        "[Enter] Open media / profile · [m] Read",
                        "[Enter] Открыть медиа / профиль · [m] Проч.",
                        "[Enter] Medya / profili aç · [m] Okundu",
                    ),
                    app.palette.style_muted(),
                )));
                v
            } else {
                vec![Line::from(Span::styled(
                    tr(l, Key::EmptyNotifications),
                    app.palette.style_muted(),
                ))]
            }
        }
        Workspace::Trackers => {
            if let Some(tr_item) = app.trackers.get(app.trackers_selected) {
                vec![
                    Line::from(Span::styled(
                        format!("@{}", tr_item.tracked_username),
                        app.palette.style_accent(),
                    )),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::Status),
                        if tr_item.enabled {
                            tr(l, Key::Active)
                        } else {
                            tr(l, Key::Paused)
                        }
                    )),
                    Line::from(format!(
                        "{}: {}",
                        loc(l, "Hədəf", "Target", "Цель", "Hedef"),
                        tr_item.target_id.as_deref().unwrap_or(tr(l, Key::All))
                    )),
                    Line::from(format_relative_time(Some(&tr_item.created_at))),
                    Line::from(""),
                    Line::from(if tr_item.note.is_empty() {
                        "—".into()
                    } else {
                        tr_item.note.clone()
                    }),
                ]
            } else {
                vec![Line::from(Span::styled(
                    tr(l, Key::EmptyTrackers),
                    app.palette.style_muted(),
                ))]
            }
        }
        Workspace::Gateway => {
            let g = &app.gateway;
            let max_keys = if g.max_keys > 0 { g.max_keys } else { 20 };
            let mut v = vec![
                Line::from(Span::styled(tr(l, Key::NavGateway), app.palette.style_accent())),
                Line::from(format!(
                    "{}: {}",
                    tr(l, Key::ShieldMode),
                    t_gateway_mode(l, &g.mode)
                )),
                Line::from(format!(
                    "{}: {}",
                    tr(l, Key::Status),
                    if g.is_operational {
                        tr(l, Key::Ready)
                    } else {
                        tr(l, Key::Off)
                    }
                )),
                Line::from(format!(
                    "{}: {}/{} ({} {})",
                    loc(l, "Hovuz", "Pool", "Пул", "Havuz"),
                    g.keys.len(),
                    max_keys,
                    g.active_key_count,
                    tr(l, Key::Active)
                )),
                Line::from(format!(
                    "{}: {} / {}",
                    tr(l, Key::GatewayQuota),
                    g.monthly_used,
                    g.monthly_limit
                )),
                Line::from(format!(
                    "{}: {} ms",
                    tr(l, Key::ShieldLatency),
                    g.last_latency_ms
                )),
            ];
            if let Some(k) = g.keys.get(app.gateway_selected) {
                let prov = crate::commands::gateway::provider_short_name(&k.provider);
                let unit = if k.credits_unit.is_empty() {
                    "calls"
                } else {
                    k.credits_unit.as_str()
                };
                v.push(Line::from(""));
                v.push(Line::from(Span::styled(
                    format!("[{}] {}", prov, k.label),
                    app.palette.style_accent(),
                )));
                v.push(Line::from(format!(
                    "{} ({}) · P{}",
                    t_gateway_status(l, &k.status, k.is_daily_limit_reached),
                    k.plan,
                    k.priority
                )));
                v.push(Line::from(format!(
                    "{}: {}/{}",
                    loc(l, "Aylıq", "Monthly", "Месяц", "Aylık"),
                    crate::commands::gateway::format_quota_amount(k.monthly_used, unit),
                    crate::commands::gateway::format_quota_amount(k.monthly_limit, unit)
                )));
                if k.daily_limit > 0 {
                    v.push(Line::from(format!(
                        "{}: {}/{}",
                        loc(l, "Günlük", "Daily", "День", "Günlük"),
                        k.daily_used,
                        k.daily_limit
                    )));
                }
                if let Some(rem) = k.remote_remaining {
                    v.push(Line::from(format!(
                        "{}: {}",
                        loc(l, "Canlı qalıq", "Live rem", "Остаток", "Canlı kalan"),
                        crate::commands::gateway::format_quota_amount(rem, unit)
                    )));
                }
                if !k.capabilities.is_empty() {
                    let caps = k
                        .capabilities
                        .iter()
                        .map(|c| t_capability(l, c))
                        .collect::<Vec<_>>()
                        .join(", ");
                    v.push(Line::from(Span::styled(
                        format!("{}: {}", tr(l, Key::GatewayScopes), caps),
                        app.palette.style_muted(),
                    )));
                }
            }
            v
        }
        Workspace::Shield => {
            let s = &app.shield;
            let mut v = vec![
                Line::from(Span::styled(tr(l, Key::NavShield), app.palette.style_accent())),
                Line::from(format!(
                    "{}: {}",
                    tr(l, Key::ShieldMode),
                    t_shield_mode(l, &s.config.mode)
                )),
                Line::from(format!(
                    "{}: {}",
                    tr(l, Key::ShieldExit),
                    s.exit_ip.as_deref().unwrap_or("—")
                )),
                Line::from(format!(
                    "{}: {} ms",
                    tr(l, Key::ShieldLatency),
                    s.latency_ms
                )),
                Line::from(format!(
                    "{}: {} ({}%)",
                    tr(l, Key::ShieldTor),
                    t_tor_state(l, &s.tor.state),
                    s.tor.bootstrap_percent
                )),
                Line::from(format!(
                    "{}: {}",
                    tr(l, Key::ShieldKillSwitch),
                    on_off(l, s.config.kill_switch_enabled)
                )),
                Line::from(format!(
                    "{}: {}/{}",
                    tr(l, Key::ShieldProxyPool),
                    s.healthy_proxy_count,
                    s.proxies.len()
                )),
            ];
            if let Some(ref err) = s.tor.error_message {
                if !err.trim().is_empty() {
                    v.push(Line::from(""));
                    v.push(Line::from(Span::styled(
                        format!("{}: {}", tr(l, Key::ShieldTorError), truncate_display(err, 60)),
                        Style::default().fg(app.palette.danger),
                    )));
                }
            }
            if let Some(p) = s.proxies.get(app.shield_selected) {
                v.push(Line::from(""));
                v.push(Line::from(Span::styled(
                    truncate_display(&p.safe_uri, 24),
                    app.palette.style_accent(),
                )));
                v.push(Line::from(format!(
                    "{} · {} ms",
                    t_proxy_status(l, p.enabled, &p.status),
                    p.latency_ms
                )));
            }
            v
        }
        Workspace::Storage => {
            if let Some(t) = app.storage.targets.get(app.storage_selected) {
                vec![
                    Line::from(Span::styled(
                        format!("@{}", t.username),
                        app.palette.style_accent(),
                    )),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::TotalSize),
                        format_bytes(t.total_bytes)
                    )),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::LblPosts),
                        format_bytes(t.posts_bytes)
                    )),
                    Line::from(format!("Reels: {}", format_bytes(t.reels_bytes))),
                    Line::from(format!(
                        "{}: {}",
                        loc(l, "Hekayələr", "Stories", "Истории", "Hikayeler"),
                        format_bytes(t.stories_bytes)
                    )),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::TabAvatars),
                        format_bytes(t.avatars_bytes)
                    )),
                ]
            } else {
                vec![
                    Line::from(Span::styled(tr(l, Key::NavStorage), app.palette.style_accent())),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::TotalSize),
                        format_bytes(app.storage.total_bytes)
                    )),
                    Line::from(format!(
                        "{}: {}",
                        tr(l, Key::HdrProfiles),
                        app.storage.targets.len()
                    )),
                ]
            }
        }
        Workspace::System => match app.system_tab {
            SystemTab::Logs => {
                if let Some(e) = app.logs.get(app.logs_selected) {
                    vec![
                        Line::from(Span::styled(
                            format!("[{}] {}", e.level, e.tag),
                            app.palette.style_accent(),
                        )),
                        Line::from(e.timestamp.clone()),
                        Line::from(""),
                        Line::from(e.message.clone()),
                    ]
                } else {
                    vec![Line::from(Span::styled(
                        tr(l, Key::EmptyLogs),
                        app.palette.style_muted(),
                    ))]
                }
            }
            SystemTab::Daemon => vec![
                Line::from(Span::styled(
                    tr(l, Key::DaemonServiceTitle),
                    app.palette.style_accent(),
                )),
                Line::from(format!("v{}", app.service_version)),
                Line::from(format!(
                    "{}: {}",
                    tr(l, Key::DaemonEnginesTitle),
                    app.providers.len()
                )),
            ],
            SystemTab::Settings => vec![
                Line::from(Span::styled(
                    tr(l, Key::SysTabSettings),
                    app.palette.style_accent(),
                )),
                Line::from(format!(
                    "{}: {}",
                    tr(l, Key::SetSpeedPreset),
                    app.settings.archiver_speed_preset
                )),
                Line::from(format!(
                    "{}: {}",
                    tr(l, Key::Workers),
                    app.settings.download_workers
                )),
                Line::from(format!(
                    "{}: {}",
                    tr(l, Key::SetLanguage),
                    app.lang.code().to_uppercase()
                )),
                Line::from(format!(
                    "{}: {}",
                    tr(l, Key::SetTheme),
                    app.cfg.theme.as_str()
                )),
            ],
        },
        _ => vec![
            Line::from(Span::styled("InstaLogger Studio", app.palette.style_accent())),
            Line::from(""),
            Line::from(format!("{}: {}", tr(l, Key::HdrProfiles), app.targets.len())),
            Line::from(format!(
                "{}: {}",
                tr(l, Key::HdrActiveDl),
                app.downloads.summary.active
            )),
            Line::from(format!(
                "{}: {}",
                tr(l, Key::HdrUnread),
                app.notifications.unread_count
            )),
            Line::from(format!(
                "{}: {}",
                tr(l, Key::NavStorage),
                format_bytes(app.storage.total_bytes)
            )),
        ],
    };
    f.render_widget(Paragraph::new(lines).wrap(Wrap { trim: true }), inner);
}
