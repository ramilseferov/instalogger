use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, Paragraph, Wrap};
use ratatui::Frame;

use crate::output::table::truncate_display;
use crate::output::{
    format_bytes, format_count, format_relative_time, format_speed, human_provider_name,
};
use crate::tui::app::*;

use super::on_off;

pub(super) fn render_inspector(f: &mut Frame, area: Rect, app: &App) {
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
        Workspace::Alerts => {
            if app.notif_rules_mode {
                if let Some(r) = app.notif_rules.get(app.rules_selected) {
                    vec![
                        Line::from(Span::styled(format!("Rule: {}", r.scope_key), app.palette.style_accent())),
                        Line::from(format!("Enabled:   {}", on_off(r.enabled))),
                        Line::from(format!("Privacy:   {}", on_off(r.privacy_change))),
                        Line::from(format!("Bio/Ava:   {} / {}", on_off(r.bio_change), on_off(r.avatar_change))),
                        Line::from(format!("Posts:     {} (Vanish: {})", on_off(r.post_count_change), on_off(r.post_vanished))),
                        Line::from(format!("Stories:   {}", on_off(r.story_added))),
                        Line::from(format!("Audience:  {} / {}", on_off(r.followers_change), on_off(r.following_change))),
                        Line::from(format!(
                            "Quiet:     {} - {}",
                            r.quiet_start.as_deref().unwrap_or("—"),
                            r.quiet_end.as_deref().unwrap_or("—")
                        )),
                        Line::from(""),
                        Line::from(Span::styled("[Space] Toggle  [q] Quiet Hours", app.palette.style_muted())),
                        Line::from(Span::styled("[g] Back to Inbox", app.palette.style_muted())),
                    ]
                } else {
                    vec![Line::from(Span::styled("No notification rules", app.palette.style_muted()))]
                }
            } else if let Some(n) = app.filtered_notifications().get(app.notif_selected) {
                vec![
                    Line::from(Span::styled(format!("@{}", n.username), app.palette.style_accent())),
                    Line::from(format!("Event:  {}", n.event_type)),
                    Line::from(format!("Status: {}", if n.is_read { "Read" } else { "Unread" })),
                    Line::from(format!("When:   {}", format_relative_time(Some(&n.timestamp)))),
                    Line::from(""),
                    Line::from(Span::styled(n.title.clone(), Style::default().fg(app.palette.text_primary).add_modifier(Modifier::BOLD))),
                    Line::from(n.body.clone()),
                    Line::from(""),
                    Line::from(Span::styled("[m] Mark Read  [M] All Read", app.palette.style_muted())),
                    Line::from(Span::styled("[d] Delete  [g] Rules Tree", app.palette.style_muted())),
                ]
            } else {
                vec![Line::from(Span::styled("Inbox clear", app.palette.style_muted()))]
            }
        }
        Workspace::Trackers => {
            if let Some(tr_item) = app.trackers.get(app.trackers_selected) {
                vec![
                    Line::from(Span::styled(format!("@{}", tr_item.tracked_username), app.palette.style_accent())),
                    Line::from(format!("State:   {}", if tr_item.enabled { "Active" } else { "Paused" })),
                    Line::from(format!("Target:  {}", tr_item.target_id.as_deref().unwrap_or("All Profiles"))),
                    Line::from(format!("Added:   {}", format_relative_time(Some(&tr_item.created_at)))),
                    Line::from(""),
                    Line::from(Span::styled("Note:", app.palette.style_muted())),
                    Line::from(if tr_item.note.is_empty() { "—".into() } else { tr_item.note.clone() }),
                    Line::from(""),
                    Line::from(Span::styled("[a] Add  [Space] Toggle  [d] Remove", app.palette.style_muted())),
                ]
            } else {
                vec![
                    Line::from(Span::styled("Comment Trackers", app.palette.style_accent())),
                    Line::from(""),
                    Line::from(Span::styled("Watch specific commenters across posts.", app.palette.style_muted())),
                    Line::from(Span::styled("[a] Add Tracker", app.palette.style_muted())),
                ]
            }
        }
        Workspace::Gateway => {
            let g = &app.gateway;
            let mut v = vec![
                Line::from(Span::styled("Cloud API Gateway", app.palette.style_accent())),
                Line::from(format!("Mode:     {}", g.mode.to_uppercase())),
                Line::from(format!("Status:   {}", if g.is_operational { "Operational" } else { "Standby / Off" })),
                Line::from(format!("Keys:     {} active / {}", g.active_key_count, g.keys.len())),
                Line::from(format!("Monthly:  {} / {}", g.monthly_used, g.monthly_limit)),
                Line::from(format!("Latency:  {} ms", g.last_latency_ms)),
            ];
            if let Some(k) = g.keys.get(app.gateway_selected) {
                v.push(Line::from(""));
                v.push(Line::from(Span::styled(format!("Selected: {}", k.label), app.palette.style_accent())));
                v.push(Line::from(format!("Slot:     {} ({})", k.status, k.plan)));
                v.push(Line::from(format!("Usage:    {}/{}", k.monthly_used, k.monthly_limit)));
            }
            v.push(Line::from(""));
            v.push(Line::from(Span::styled("[a] Key  [m] Mode  [t] Test", app.palette.style_muted())));
            v
        }
        Workspace::Shield => {
            let s = &app.shield;
            let mut v = vec![
                Line::from(Span::styled("Network Shield", app.palette.style_accent())),
                Line::from(format!("Mode:      {}", s.config.mode.to_uppercase())),
                Line::from(format!("Route:     {}", if s.active_route_label.is_empty() { "Direct" } else { &s.active_route_label })),
                Line::from(format!("Exit IP:   {}", s.exit_ip.as_deref().unwrap_or("—"))),
                Line::from(format!("Country:   {}", s.exit_country.as_deref().unwrap_or("—"))),
                Line::from(format!("Latency:   {} ms", s.latency_ms)),
                Line::from(format!("Tor:       {} ({}%)", if s.tor.state.is_empty() { "stopped" } else { &s.tor.state }, s.tor.bootstrap_percent)),
                Line::from(format!("KillSw:    {}", on_off(s.config.kill_switch_enabled))),
                Line::from(format!("Proxies:   {}/{} healthy", s.healthy_proxy_count, s.proxies.len())),
            ];
            if let Some(p) = s.proxies.get(app.shield_selected) {
                v.push(Line::from(""));
                v.push(Line::from(Span::styled(truncate_display(&p.safe_uri, 24), app.palette.style_accent())));
                v.push(Line::from(format!("Node: {} · {} ms", p.status, p.latency_ms)));
            }
            v.push(Line::from(""));
            v.push(Line::from(Span::styled("[m] Mode  [r] New IP  [t] Test", app.palette.style_muted())));
            v
        }
        Workspace::Storage => {
            if let Some(t) = app.storage.targets.get(app.storage_selected) {
                vec![
                    Line::from(Span::styled(format!("@{}", t.username), app.palette.style_accent())),
                    Line::from(format!("Total:   {}", format_bytes(t.total_bytes))),
                    Line::from(format!("Posts:   {}", format_bytes(t.posts_bytes))),
                    Line::from(format!("Reels:   {}", format_bytes(t.reels_bytes))),
                    Line::from(format!("Stories: {}", format_bytes(t.stories_bytes))),
                    Line::from(format!("Avatars: {}", format_bytes(t.avatars_bytes))),
                    Line::from(""),
                    Line::from(Span::styled("[z] Export ZIP  [m] Clean Media", app.palette.style_muted())),
                    Line::from(Span::styled("[o] Prune Orphans  [l] Logs", app.palette.style_muted())),
                ]
            } else {
                vec![
                    Line::from(Span::styled("Vault Storage", app.palette.style_accent())),
                    Line::from(format!("Total: {}", format_bytes(app.storage.total_bytes))),
                    Line::from(format!("Profiles: {}", app.storage.targets.len())),
                ]
            }
        }
        Workspace::System => match app.system_tab {
            SystemTab::Logs => {
                if let Some(e) = app.logs.get(app.logs_selected) {
                    vec![
                        Line::from(Span::styled(format!("[{}] {}", e.level, e.tag), app.palette.style_accent())),
                        Line::from(format!("Time: {}", e.timestamp)),
                        Line::from(""),
                        Line::from(e.message.clone()),
                        Line::from(""),
                        Line::from(Span::styled("[Enter] Full Log  [/] Search  [e] Export", app.palette.style_muted())),
                    ]
                } else {
                    vec![Line::from(Span::styled("No log selected", app.palette.style_muted()))]
                }
            }
            SystemTab::Daemon => vec![
                Line::from(Span::styled("Background Service", app.palette.style_accent())),
                Line::from(format!("Version: v{}", app.service_version)),
                Line::from(format!("Engines: {} tracked", app.providers.len())),
                Line::from(""),
                Line::from(Span::styled("[d] Restart  [u] Check Updates", app.palette.style_muted())),
                Line::from(Span::styled("[r] Reset Engine Cooldowns", app.palette.style_muted())),
            ],
            SystemTab::Settings => vec![
                Line::from(Span::styled("System Settings", app.palette.style_accent())),
                Line::from(format!("Preset:   {}", app.settings.archiver_speed_preset)),
                Line::from(format!("Workers:  {}", app.settings.download_workers)),
                Line::from(format!("Language: {}", app.lang.code().to_uppercase())),
                Line::from(format!("Theme:    {}", app.cfg.theme.as_str())),
                Line::from(""),
                Line::from(Span::styled("[Enter/Space] Toggle or Edit", app.palette.style_muted())),
                Line::from(Span::styled("[←/→] Settings / Logs / Daemon", app.palette.style_muted())),
            ],
        },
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

