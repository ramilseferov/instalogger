mod chrome;
mod inspector;
mod profile;
mod workspaces;

use ratatui::layout::{Alignment, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{tr, Key};
use crate::theme::{logo_tui_lines, LogoSize};
use crate::tui::app::*;
use crate::tui::layout::{centered_rect, split_frame, Breakpoint};
use crate::tui::widgets::{render_modal, render_toast};

use chrome::{render_footer, render_header, render_nav_sidebar, render_nav_topbar};
use inspector::render_inspector;
use profile::render_profile_detail;
use workspaces::{
    render_account, render_alerts, render_backup, render_downloads, render_gateway,
    render_profiles, render_shield, render_storage, render_system, render_trackers,
};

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
            tr(app.lang, Key::OfflineStarting)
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
        tr(app.lang, Key::LockFooterHint),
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


pub(super) fn yn(b: bool) -> &'static str {
    if b { "✓" } else { "·" }
}


pub(super) fn scope_pill(p: &crate::theme::Palette, label: &str, enabled: bool) -> Span<'static> {
    if enabled {
        Span::styled(label.to_string(), Style::default().fg(p.success))
    } else {
        Span::styled(label.to_string(), p.style_muted())
    }
}


pub(super) fn on_off(lang: crate::config::Lang, b: bool) -> &'static str {
    crate::i18n::t_on_off(lang, b)
}

