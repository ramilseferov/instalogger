use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, Paragraph};
use ratatui::Frame;

use crate::i18n::{tr, Key};
use crate::output::table::truncate_display;
use crate::output::{format_bytes, format_speed};
use crate::tui::app::*;
use crate::tui::layout::Breakpoint;

pub(super) fn render_nav_sidebar(f: &mut Frame, area: Rect, app: &App) {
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

pub(super) fn render_nav_topbar(f: &mut Frame, area: Rect, app: &App) {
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

pub(super) fn render_header(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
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
                    "[{}/{}] {}",
                    (app.workspace as usize) + 1,
                    Workspace::ALL.len(),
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


pub(super) fn render_footer(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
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
