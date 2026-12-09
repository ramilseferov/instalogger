mod activity;
mod overview;
mod tabs;

use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, Paragraph};
use ratatui::Frame;

use crate::i18n::{tr, Key};
use crate::output::table::truncate_display;
use crate::tui::app::{App, ProfileTab};
use crate::tui::layout::Breakpoint;

pub(super) fn render_profile_detail(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let Some(ref target) = app.detail_target else {
        return;
    };
    let l = app.lang;
    let p = &app.palette;

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([
            Constraint::Length(2),
            Constraint::Length(2),
            Constraint::Min(6),
            Constraint::Length(1),
        ])
        .split(area);

    let status_color = match target.status.as_str() {
        "active" => p.success,
        "paused" => p.warning,
        _ => p.danger,
    };
    let mut hdr_spans = vec![
        Span::styled(format!(" @{} ", target.username), p.style_accent()),
        Span::styled(
            format!("{}  ", truncate_display(&target.full_name, 26)),
            p.style_muted(),
        ),
        Span::styled(
            format!("[{}] ", target.status.to_uppercase()),
            Style::default().fg(status_color).add_modifier(Modifier::BOLD),
        ),
        Span::styled(
            if target.is_private {
                format!("[{}] ", tr(l, Key::Private))
            } else {
                format!("[{}] ", tr(l, Key::Public))
            },
            p.style_muted(),
        ),
    ];
    if target.turbo_mode {
        hdr_spans.push(Span::styled(
            format!("[{}] ", tr(l, Key::Turbo)),
            Style::default().fg(p.warning).add_modifier(Modifier::BOLD),
        ));
    }
    hdr_spans.push(Span::styled(format!("  [Esc] {}", tr(l, Key::Back)), p.style_muted()));

    f.render_widget(
        Paragraph::new(Line::from(hdr_spans)).block(
            Block::default()
                .borders(Borders::BOTTOM)
                .border_style(p.style_border(false)),
        ),
        chunks[0],
    );

    let mut tab_spans = Vec::new();
    for tab in ProfileTab::ALL {
        let style = if tab == app.detail_tab {
            p.style_selected()
        } else {
            p.style_muted()
        };
        tab_spans.push(Span::styled(format!(" {} ", tab.title(l)), style));
        tab_spans.push(Span::raw(" "));
    }
    f.render_widget(
        Paragraph::new(Line::from(tab_spans)).block(
            Block::default()
                .borders(Borders::BOTTOM)
                .border_style(p.style_border(false)),
        ),
        chunks[1],
    );

    match app.detail_tab {
        ProfileTab::Overview => overview::render_overview(f, chunks[2], app, target, bp),
        ProfileTab::Media => tabs::render_media(f, chunks[2], app),
        ProfileTab::Avatars => tabs::render_avatars(f, chunks[2], app),
        ProfileTab::Followers => tabs::render_followers(f, chunks[2], app),
        ProfileTab::Comments => tabs::render_comments(f, chunks[2], app),
        ProfileTab::Reposts => tabs::render_reposts(f, chunks[2], app),
        ProfileTab::Timeline => tabs::render_timeline(f, chunks[2], app),
        ProfileTab::Activity => activity::render_activity(f, chunks[2], app, bp),
        ProfileTab::Policies => tabs::render_policies(f, chunks[2], app, target),
    }

    let hint = match app.detail_tab {
        ProfileTab::Overview => "[←/→/Tab] Tabs  [v] Card  [[ / ]] Range  [m] Series  [c] Check  [s] Sync  [R] Refresh  [Esc] Back",
        ProfileTab::Media => "[↑/↓] Select  [Enter] View  [f] Type  [/] Search  [d] Delete  [v] Card  [Esc] Back",
        ProfileTab::Avatars => "[↑/↓] Select  [Enter] View  [c] Check & Archive  [d] Delete  [Esc] Back",
        ProfileTab::Followers => "[↑/↓] Select  [f] Followers/Following/Audits  [/] Search  [s] Sync  [Esc] Back",
        ProfileTab::Comments => "[↑/↓] Select  [Enter] Read  [p] Post  [f] Filter  [/] Search  [s] Sync Post  [A] Batch All  [X] Stop  [t] Track  [e] Export",
        ProfileTab::Reposts => "[↑/↓] Select  [Enter/o] Open  [s] Sync Reposts  [Esc] Back",
        ProfileTab::Timeline => "[↑/↓] Select  [Enter] Inspect Diff  [R] Refresh  [Esc] Back",
        ProfileTab::Activity => "[[ / ]] Range  [f] Category  [v/m] Matrix/Calendar  [C] Card  [R] Refresh  [Esc] Back",
        ProfileTab::Policies => "[↑/↓] Select  [Enter/Space] Edit  [f] Flush Follower Pool  [Esc] Back",
    };
    f.render_widget(
        Paragraph::new(Span::styled(
            truncate_display(hint, chunks[3].width as usize),
            p.style_muted(),
        )),
        chunks[3],
    );
}
