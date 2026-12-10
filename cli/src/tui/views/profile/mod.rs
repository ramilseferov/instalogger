mod activity;
mod overview;
mod tabs;

use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, Paragraph};
use ratatui::Frame;

use crate::i18n::{loc, t_target_status, tr, Key};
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
            format!("[{}] ", t_target_status(l, &target.status).to_uppercase()),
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
        ProfileTab::Overview => loc(
            l,
            "[←/→/Tab] Vərəqlər  [v] Kart  [[ / ]] Aralıq  [m] Seriya  [c] Yoxla  [s] Sinxr  [R] Yenilə  [Esc] Geri",
            "[←/→/Tab] Tabs  [v] Card  [[ / ]] Range  [m] Series  [c] Check  [s] Sync  [R] Refresh  [Esc] Back",
            "[←/→/Tab] Вкладки  [v] Карта  [[ / ]] Период  [m] Серия  [c] Пров.  [s] Синхр  [R] Обнов.  [Esc] Назад",
            "[←/→/Tab] Sekmeler  [v] Kart  [[ / ]] Aralık  [m] Seri  [c] Kontrol  [s] Eşitle  [R] Yenile  [Esc] Geri",
        ),
        ProfileTab::Media => loc(
            l,
            "[↑/↓] Seç  [Enter] Bax  [f] Növ  [/] Axtar  [d] Sil  [v] Kart  [Esc] Geri",
            "[↑/↓] Select  [Enter] View  [f] Type  [/] Search  [d] Delete  [v] Card  [Esc] Back",
            "[↑/↓] Выбор  [Enter] Просм.  [f] Тип  [/] Поиск  [d] Удал.  [v] Карта  [Esc] Назад",
            "[↑/↓] Seç  [Enter] Görüntüle  [f] Tür  [/] Ara  [d] Sil  [v] Kart  [Esc] Geri",
        ),
        ProfileTab::Avatars => loc(
            l,
            "[↑/↓] Seç  [Enter] Bax  [c] Yoxla və Arxivlə  [d] Sil  [Esc] Geri",
            "[↑/↓] Select  [Enter] View  [c] Check & Archive  [d] Delete  [Esc] Back",
            "[↑/↓] Выбор  [Enter] Просм.  [c] Пров. и архив  [d] Удал.  [Esc] Назад",
            "[↑/↓] Seç  [Enter] Görüntüle  [c] Kontrol ve Arşivle  [d] Sil  [Esc] Geri",
        ),
        ProfileTab::Followers => loc(
            l,
            "[↑/↓] Seç  [f] İzləyici/İzlənilən/Audit  [/] Axtar  [s] Sinxr  [Esc] Geri",
            "[↑/↓] Select  [f] Followers/Following/Audits  [/] Search  [s] Sync  [Esc] Back",
            "[↑/↓] Выбор  [f] Подписчики/Подписки/Аудит  [/] Поиск  [s] Синхр  [Esc] Назад",
            "[↑/↓] Seç  [f] Takipçi/Takip/Denetim  [/] Ara  [s] Eşitle  [Esc] Geri",
        ),
        ProfileTab::Comments => loc(
            l,
            "[↑/↓] Seç  [Enter] Oxu  [p] Paylaşım  [f] Filtr  [/] Axtar  [s] Sinxr  [A] Hamısı  [X] Dayandır  [t] İzlə  [e] İxrac",
            "[↑/↓] Select  [Enter] Read  [p] Post  [f] Filter  [/] Search  [s] Sync Post  [A] Batch All  [X] Stop  [t] Track  [e] Export",
            "[↑/↓] Выбор  [Enter] Читать  [p] Пост  [f] Фильтр  [/] Поиск  [s] Синхр  [A] Все  [X] Стоп  [t] Следить  [e] Экспорт",
            "[↑/↓] Seç  [Enter] Oku  [p] Gönderi  [f] Filtre  [/] Ara  [s] Eşitle  [A] Tümü  [X] Durdur  [t] Takip  [e] Dışa Aktar",
        ),
        ProfileTab::Reposts => loc(
            l,
            "[↑/↓] Seç  [Enter/o] Aç  [s] Repostları Sinxr  [Esc] Geri",
            "[↑/↓] Select  [Enter/o] Open  [s] Sync Reposts  [Esc] Back",
            "[↑/↓] Выбор  [Enter/o] Открыть  [s] Синхр репостов  [Esc] Назад",
            "[↑/↓] Seç  [Enter/o] Aç  [s] Repostları Eşitle  [Esc] Geri",
        ),
        ProfileTab::Timeline => loc(
            l,
            "[↑/↓] Seç  [Enter] Fərqə Bax  [R] Yenilə  [Esc] Geri",
            "[↑/↓] Select  [Enter] Inspect Diff  [R] Refresh  [Esc] Back",
            "[↑/↓] Выбор  [Enter] Различия  [R] Обнов.  [Esc] Назад",
            "[↑/↓] Seç  [Enter] Farkı İncele  [R] Yenile  [Esc] Geri",
        ),
        ProfileTab::Activity => loc(
            l,
            "[[ / ]] Aralıq  [f] Kateqoriya  [v/m] Matris/Təqvim  [C] Kart  [R] Yenilə  [Esc] Geri",
            "[[ / ]] Range  [f] Category  [v/m] Matrix/Calendar  [C] Card  [R] Refresh  [Esc] Back",
            "[[ / ]] Период  [f] Категория  [v/m] Матрица/Календарь  [C] Карта  [R] Обнов.  [Esc] Назад",
            "[[ / ]] Aralık  [f] Kategori  [v/m] Matris/Takvim  [C] Kart  [R] Yenile  [Esc] Geri",
        ),
        ProfileTab::Policies => loc(
            l,
            "[↑/↓] Seç  [Enter/Space] Redaktə  [f] İzləyici Hovuzunu Təmizlə  [Esc] Geri",
            "[↑/↓] Select  [Enter/Space] Edit  [f] Flush Follower Pool  [Esc] Back",
            "[↑/↓] Выбор  [Enter/Space] Изменить  [f] Сбросить пул  [Esc] Назад",
            "[↑/↓] Seç  [Enter/Space] Düzenle  [f] Takipçi Havuzunu Temizle  [Esc] Geri",
        ),
    };
    f.render_widget(
        Paragraph::new(Span::styled(
            truncate_display(hint, chunks[3].width as usize),
            p.style_muted(),
        )),
        chunks[3],
    );
}
