mod alerts;
mod chrome;
mod downloads;
mod inspector;
mod network;
mod profile;
mod profiles;
mod storage;
mod system;

use ratatui::layout::{Alignment, Rect};
use ratatui::style::{Color, Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, Padding, Paragraph, Wrap};
use ratatui::Frame;

use crate::config::Lang;
use crate::i18n::{t_on_off, tr, Key};
use crate::theme::{logo_tui_lines, LogoSize, Palette};
use crate::tui::app::{App, Modal, Screen, Workspace};
use crate::tui::layout::{centered_rect, split_frame, Breakpoint};
use crate::tui::widgets::{render_modal, render_toast};

use alerts::{render_alerts, render_trackers};
use chrome::{render_footer, render_header, render_nav_sidebar, render_nav_topbar};
use downloads::render_downloads;
use inspector::render_inspector;
use network::{render_gateway, render_shield};
use profile::render_profile_detail;
use profiles::render_profiles;
use storage::{render_account, render_backup, render_storage};
use system::render_system;

pub fn render(f: &mut Frame, app: &App) {
    let area = f.area();
    if app.palette.bg_canvas != Color::Reset {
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
    f.render_widget(
        Paragraph::new(msg)
            .alignment(Alignment::Center)
            .style(app.palette.style_muted())
            .wrap(Wrap { trim: true }),
        area,
    );
}

fn render_offline_screen(f: &mut Frame, area: Rect, app: &App) {
    let wide_card = area.width >= 60;
    let rect = centered_rect(if wide_card { 84 } else { 94 }, if wide_card { 18 } else { 16 }, area);
    let logo_size = logo_size_for_card(rect.width);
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
        Span::styled(
            tr(app.lang, Key::OfflineRetryHint),
            Style::default().fg(app.palette.text_primary),
        ),
        Span::raw("   "),
        Span::styled(format!("[q] {}", tr(app.lang, Key::Quit)), app.palette.style_muted()),
    ]));

    f.render_widget(
        Paragraph::new(lines)
            .block(
                Block::default()
                    .borders(Borders::ALL)
                    .border_style(app.palette.style_border(true))
                    .padding(Padding::new(2, 2, 1, 1)),
            )
            .wrap(Wrap { trim: false }),
        rect,
    );
}

fn render_lock_screen(f: &mut Frame, area: Rect, app: &App) {
    let wide_card = area.width >= 60;
    let rect = centered_rect(if wide_card { 84 } else { 94 }, if wide_card { 19 } else { 17 }, area);
    let logo_size = logo_size_for_card(rect.width);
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
    } else if app.pin_visible {
        format!(
            "{}  ({})",
            app.pin_buffer
                .chars()
                .map(|c| c.to_string())
                .collect::<Vec<_>>()
                .join(" "),
            app.pin_buffer.len()
        )
    } else {
        format!("{} ({})", dot.repeat(app.pin_buffer.len()).trim_end(), app.pin_buffer.len())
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
    if app.pin_submitting {
        lines.push(Line::from(Span::styled(
            crate::i18n::loc(
                app.lang,
                "PIN yoxlanılır...",
                "Verifying PIN...",
                "Проверка PIN...",
                "PIN doğrulanıyor...",
            ),
            Style::default().fg(app.palette.accent),
        )));
    } else if let Some(ref err) = app.lock_error {
        lines.push(Line::from(Span::styled(
            err.clone(),
            Style::default().fg(app.palette.danger),
        )));
    }
    lines.push(Line::from(""));
    lines.push(Line::from(Span::styled(
        format!(
            "{}   {}",
            tr(app.lang, Key::LockFooterHint),
            crate::i18n::loc(
                app.lang,
                "[v] Göstər/Gizlət   [Ctrl+U] Təmizlə",
                "[v] Show/Hide   [Ctrl+U] Clear",
                "[v] Показ./Скрыть   [Ctrl+U] Очист.",
                "[v] Göster/Gizle   [Ctrl+U] Temizle"
            )
        ),
        app.palette.style_muted(),
    )));

    f.render_widget(
        Paragraph::new(lines)
            .block(
                Block::default()
                    .borders(Borders::ALL)
                    .border_style(app.palette.style_border(true))
                    .padding(Padding::new(2, 2, 1, 1)),
            )
            .wrap(Wrap { trim: false }),
        rect,
    );
}

fn logo_size_for_card(width: u16) -> LogoSize {
    if width >= 56 {
        LogoSize::Full
    } else if width >= 42 {
        LogoSize::Compact
    } else {
        LogoSize::Mini
    }
}

fn render_main_studio(f: &mut Frame, area: Rect, app: &App) {
    let zones = split_frame(area, app.show_inspector);

    if let Some(nav_rect) = zones.nav {
        if zones.bp == Breakpoint::Wide {
            render_nav_sidebar(f, nav_rect, app);
        } else {
            render_nav_topbar(f, nav_rect, app);
        }
    }

    render_header(f, zones.header, app, zones.bp);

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

    if let Some(insp) = zones.inspector {
        render_inspector(f, insp, app);
    }

    render_footer(f, zones.footer, app, zones.bp);
}

pub(super) fn yn(b: bool) -> &'static str {
    if b { "✓" } else { "·" }
}

pub(super) fn scope_pill(p: &Palette, label: &str, enabled: bool) -> Span<'static> {
    if enabled {
        Span::styled(label.to_string(), Style::default().fg(p.success))
    } else {
        Span::styled(label.to_string(), p.style_muted())
    }
}

pub(super) fn on_off(lang: Lang, b: bool) -> &'static str {
    t_on_off(lang, b)
}
