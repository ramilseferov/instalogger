use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, ListState, Padding, Paragraph, Wrap};
use ratatui::Frame;

use crate::i18n::{loc, tr, Key};
use crate::output::format_bytes;
use crate::output::table::truncate_display;
use crate::tui::app::App;
use crate::tui::layout::Breakpoint;
use crate::tui::widgets::segmented_bar_spans;

pub(super) fn render_account(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;

    let session_span = if app.settings.has_session_cookie {
        Span::styled(tr(l, Key::Connected), Style::default().fg(p.success).add_modifier(Modifier::BOLD))
    } else {
        Span::styled(tr(l, Key::NotLinked), Style::default().fg(p.warning))
    };

    let pin_span = if app.auth.enabled {
        Span::styled(
            format!("{} ({}: {}m)", tr(l, Key::Enabled), tr(l, Key::AccAutoLock), app.auth.timeout_minutes),
            Style::default().fg(p.success).add_modifier(Modifier::BOLD),
        )
    } else {
        Span::styled(tr(l, Key::Disabled), p.style_muted())
    };

    let vault_span = if app.auth.vault_isolated || app.storage.vault_isolated {
        Span::styled(tr(l, Key::VaultProtected), Style::default().fg(p.success))
    } else {
        Span::styled(tr(l, Key::VaultStandard), p.style_muted())
    };

    let lines = vec![
        Line::from(""),
        Line::from(Span::styled(
            format!("  {}", tr(l, Key::AccSessionTitle)),
            Style::default().fg(p.text_primary).add_modifier(Modifier::BOLD),
        )),
        Line::from(vec![
            Span::styled(format!("    {}: ", tr(l, Key::Status)), p.style_muted()),
            session_span,
        ]),
        Line::from(Span::styled(
            format!("    {}", tr(l, Key::AccSessionActions)),
            p.style_accent(),
        )),
        Line::from(""),
        Line::from(Span::styled(
            format!("  {}", tr(l, Key::AccPinTitle)),
            Style::default().fg(p.text_primary).add_modifier(Modifier::BOLD),
        )),
        Line::from(vec![
            Span::styled(format!("    {}: ", tr(l, Key::Status)), p.style_muted()),
            pin_span,
        ]),
        Line::from(Span::styled(
            format!("    {}", tr(l, Key::AccPinActions)),
            p.style_accent(),
        )),
        Line::from(""),
        Line::from(Span::styled(
            format!("  {}", tr(l, Key::AccVaultTitle)),
            Style::default().fg(p.text_primary).add_modifier(Modifier::BOLD),
        )),
        Line::from(vec![
            Span::styled(format!("    {}: ", tr(l, Key::AccVaultLabel)), p.style_muted()),
            vault_span,
        ]),
    ];

    let widget = Paragraph::new(lines)
        .block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(p.style_border(true))
                .padding(Padding::new(1, 1, 0, 0))
                .title(format!(" {} ", tr(l, Key::NavAccount))),
        )
        .wrap(Wrap { trim: false });
    f.render_widget(widget, area);
}

pub(super) fn render_storage(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let l = app.lang;
    let p = &app.palette;
    let st = &app.storage;

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(7), Constraint::Min(6)])
        .split(area);

    let bar_w = chunks[0].width.saturating_sub(4) as usize;
    let cache_bytes = st.repost_cache_bytes + st.comment_cache_bytes;
    let segments = [
        (st.archives_bytes, p.accent),
        (st.db_bytes, p.success),
        (cache_bytes, p.warning),
        (st.logs_bytes, p.text_muted),
        (st.orphan_bytes, p.danger),
    ];

    let vault_lbl = if st.vault_isolated {
        tr(l, Key::VaultProtected)
    } else {
        tr(l, Key::VaultStandard)
    };

    let summary_lines = vec![
        Line::from(vec![
            Span::styled(
                format!("{}: {}  ·  ", tr(l, Key::TotalSize), format_bytes(st.total_bytes)),
                Style::default().fg(p.text_primary).add_modifier(Modifier::BOLD),
            ),
            Span::styled(
                format!("{}: {}", tr(l, Key::AccVaultLabel), vault_lbl),
                if st.vault_isolated {
                    Style::default().fg(p.success)
                } else {
                    p.style_muted()
                },
            ),
        ]),
        Line::from(segmented_bar_spans(p, &segments, st.total_bytes, bar_w)),
        Line::from(vec![
            Span::styled("■ ", Style::default().fg(p.accent)),
            Span::raw(format!("{}: {}  ", tr(l, Key::StorageArchives), format_bytes(st.archives_bytes))),
            Span::styled("■ ", Style::default().fg(p.success)),
            Span::raw(format!("{}: {}  ", tr(l, Key::StorageDb), format_bytes(st.db_bytes))),
            Span::styled("■ ", Style::default().fg(p.warning)),
            Span::raw(format!("{}: {}  ", tr(l, Key::StorageCache), format_bytes(cache_bytes))),
            Span::styled("■ ", Style::default().fg(p.text_muted)),
            Span::raw(format!(
                "{}: {}  ",
                tr(l, Key::SysTabLogs),
                format_bytes(st.logs_bytes)
            )),
            Span::styled("■ ", Style::default().fg(p.danger)),
            Span::raw(format!(
                "{}: {} ({})",
                loc(l, "Artıqlar", "Orphans", "Сироты", "Artıklar"),
                format_bytes(st.orphan_bytes),
                st.orphan_dirs
            )),
        ]),
        Line::from(Span::styled(
            format!(
                "[z] ZIP  [m] {}  [l] {} ({})  [c] {} ({})  [o] {} ({} · {})",
                loc(l, "Profili Təmizlə", "Clean Profile", "Очист. профиль", "Profili Temizle"),
                tr(l, Key::SysTabLogs),
                format_bytes(st.logs_bytes),
                tr(l, Key::StorageCache),
                format_bytes(cache_bytes),
                loc(l, "Artıqlar", "Orphans", "Сироты", "Artıklar"),
                st.orphan_dirs,
                format_bytes(st.orphan_bytes)
            ),
            p.style_muted(),
        )),
    ];

    f.render_widget(
        Paragraph::new(summary_lines)
            .block(
                Block::default()
                    .borders(Borders::ALL)
                    .border_style(p.style_border(false))
                    .title(format!(" {} ", tr(l, Key::NavStorage))),
            )
            .wrap(Wrap { trim: true }),
        chunks[0],
    );

    let list_block = Block::default()
        .borders(Borders::ALL)
        .border_style(p.style_border(true))
        .title(format!(" {} ({}) ", tr(l, Key::HdrProfiles), st.targets.len()));

    if st.targets.is_empty() {
        f.render_widget(
            Paragraph::new(format!("\n  {}", tr(l, Key::EmptyProfiles)))
                .style(p.style_muted())
                .block(list_block),
            chunks[1],
        );
        return;
    }

    let items: Vec<ListItem> = st
        .targets
        .iter()
        .map(|t| {
            let text = if bp == Breakpoint::Compact {
                format!(
                    " @{:<16} {:>9} ({} {})",
                    truncate_display(&t.username, 16),
                    format_bytes(t.total_bytes),
                    t.file_count,
                    tr(l, Key::StorageFiles)
                )
            } else {
                format!(
                    " @{:<18} {:>9}  {}:{:>8}  Reels:{:>8}  {}:{:>8}  ({} {})",
                    truncate_display(&t.username, 18),
                    format_bytes(t.total_bytes),
                    tr(l, Key::LblPosts),
                    format_bytes(t.posts_bytes),
                    format_bytes(t.reels_bytes),
                    loc(l, "Hekayələr", "Stories", "Истории", "Hikayeler"),
                    format_bytes(t.stories_bytes),
                    t.file_count,
                    tr(l, Key::StorageFiles)
                )
            };
            ListItem::new(Line::from(Span::styled(text, Style::default().fg(p.text_primary))))
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.storage_selected.min(items.len() - 1)));
    f.render_stateful_widget(
        List::new(items)
            .block(list_block)
            .highlight_style(p.style_selected()),
        chunks[1],
        &mut state,
    );
}

pub(super) fn render_backup(f: &mut Frame, area: Rect, app: &App) {
    let l = app.lang;
    let p = &app.palette;

    let options = [
        (tr(l, Key::BackupFullJson), tr(l, Key::BackupFullJsonDesc)),
        (tr(l, Key::BackupTargetsJson), tr(l, Key::BackupTargetsJsonDesc)),
        (tr(l, Key::BackupTargetsCsv), tr(l, Key::BackupTargetsCsvDesc)),
        (tr(l, Key::BackupRestoreMerge), tr(l, Key::BackupRestoreMergeDesc)),
        (tr(l, Key::BackupRestoreSkip), tr(l, Key::BackupRestoreSkipDesc)),
    ];

    let items: Vec<ListItem> = options
        .iter()
        .enumerate()
        .map(|(idx, (title, desc))| {
            let prefix = if idx == app.backup_cursor { "▸ " } else { "  " };
            ListItem::new(vec![
                Line::from(Span::styled(
                    format!("{}{}", prefix, title),
                    Style::default().fg(p.text_primary).add_modifier(Modifier::BOLD),
                )),
                Line::from(Span::styled(format!("    {}", desc), p.style_muted())),
                Line::from(""),
            ])
        })
        .collect();

    let mut state = ListState::default();
    state.select(Some(app.backup_cursor.min(options.len() - 1)));
    let list = List::new(items)
        .block(
            Block::default()
                .borders(Borders::ALL)
                .border_style(p.style_border(true))
                .padding(Padding::new(1, 1, 1, 0))
                .title(format!(
                    " {} · [Enter] {} ",
                    tr(l, Key::NavBackup),
                    loc(l, "İcra et", "Run", "Выполнить", "Çalıştır")
                )),
        )
        .highlight_style(p.style_selected());
    f.render_stateful_widget(list, area, &mut state);
}
