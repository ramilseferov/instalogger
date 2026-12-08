use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, List, ListItem, Paragraph};
use ratatui::Frame;

use crate::config::Lang;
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

/// Sliding-window top tab bar that centers the active workspace and uses `◀`/`▶`
/// overflow indicators so tab labels NEVER clip mid-word on narrow terminals.
pub(super) fn render_nav_topbar(f: &mut Frame, area: Rect, app: &App) {
    let max_w = area.width as usize;
    let active_idx = app.workspace as usize;

    let labels: Vec<String> = Workspace::ALL
        .iter()
        .enumerate()
        .map(|(i, &ws)| {
            let key_lbl = if i == 9 { "0".to_string() } else { (i + 1).to_string() };
            let name_cap = if max_w >= 96 { 12 } else if max_w >= 68 { 10 } else { 8 };
            format!(" {}:{} ", key_lbl, truncate_display(ws.label(app.lang), name_cap))
        })
        .collect();
    let widths: Vec<usize> = labels.iter().map(|s| s.chars().count()).collect();

    // Reserve space for potential left/right overflow arrows ("◀ " / " ▶")
    let arrow_reserve = 4usize;
    let budget = max_w.saturating_sub(arrow_reserve).max(12);

    let mut start = active_idx;
    let mut end = active_idx;
    let mut used = widths[active_idx];

    loop {
        let can_left = start > 0 && used + widths[start - 1] <= budget;
        let can_right = end + 1 < labels.len() && used + widths[end + 1] <= budget;
        if !can_left && !can_right {
            break;
        }
        // Grow symmetrically around active tab, preferring right slightly first
        if can_right && (!can_left || (end - active_idx) <= (active_idx - start)) {
            end += 1;
            used += widths[end];
        } else if can_left {
            start -= 1;
            used += widths[start];
        }
    }

    let mut spans = Vec::new();
    if start > 0 {
        spans.push(Span::styled(
            if app.palette.unicode { "◀ " } else { "< " },
            app.palette.style_accent(),
        ));
    }
    for i in start..=end {
        let is_cur = i == active_idx;
        spans.push(Span::styled(
            labels[i].clone(),
            if is_cur {
                app.palette.style_selected()
            } else {
                app.palette.style_muted()
            },
        ));
    }
    if end + 1 < labels.len() {
        spans.push(Span::styled(
            if app.palette.unicode { " ▶" } else { " >" },
            app.palette.style_accent(),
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
        "{}: {} · {}: {} ({}) · {}: {}",
        tr(app.lang, Key::HdrProfiles),
        app.targets.len(),
        tr(app.lang, Key::HdrActiveDl),
        dl.active,
        format_speed(dl.total_speed_bps),
        tr(app.lang, Key::HdrUnread),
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

fn footer_hints(lang: Lang, ws: Workspace, compact: bool) -> &'static str {
    if compact {
        return match (lang, ws) {
            (Lang::Az, Workspace::Profiles) => "[a]Əlavə [Enter]Aç [s]Sinxr [Tab]Növb [?]",
            (Lang::Az, Workspace::Downloads) => "[p]Pauza [P]Hamısı [r]Təkrar [c]Təmizlə [?]",
            (Lang::Az, Workspace::Alerts) => "[m]Oxu [M]Hamısı [g]Qayda [Tab]Növb [?]",
            (Lang::Az, Workspace::Gateway) => "[a]Açar [m]Rejim [t]Test [Tab]Növb [?]",
            (Lang::Az, Workspace::Shield) => "[m]Rejim [r]IP [t]Test [x]Tor [T]Hovuz [?]",
            (Lang::Az, _) => "[1-0/Tab]Ekran [:]Keçid [L]Kilid [?] [q]",

            (Lang::Ru, Workspace::Profiles) => "[a]Доб. [Enter]Откр [s]Синхр [Tab]Дал [?]",
            (Lang::Ru, Workspace::Downloads) => "[p]Пауза [P]Все [r]Повтор [c]Очист [?]",
            (Lang::Ru, Workspace::Alerts) => "[m]Проч [M]Все [g]Правила [Tab]Дал [?]",
            (Lang::Ru, Workspace::Gateway) => "[a]Ключ [m]Режим [t]Тест [Tab]Дал [?]",
            (Lang::Ru, Workspace::Shield) => "[m]Режим [r]IP [t]Тест [x]Tor [T]Все [?]",
            (Lang::Ru, _) => "[1-0/Tab]Разделы [:]Поиск [L]Блок [?] [q]",

            (Lang::Tr, Workspace::Profiles) => "[a]Ekle [Enter]Aç [s]Eşitle [Tab]İleri [?]",
            (Lang::Tr, Workspace::Downloads) => "[p]Durak [P]Tümü [r]Tekrar [c]Temizle [?]",
            (Lang::Tr, Workspace::Alerts) => "[m]Oku [M]Tümü [g]Kural [Tab]İleri [?]",
            (Lang::Tr, Workspace::Gateway) => "[a]Anahtar [m]Mod [t]Test [Tab]İleri [?]",
            (Lang::Tr, Workspace::Shield) => "[m]Mod [r]IP [t]Test [x]Tor [T]Havuz [?]",
            (Lang::Tr, _) => "[1-0/Tab]Ekran [:]Geçiş [L]Kilit [?] [q]",

            (_, Workspace::Profiles) => "[a]Add [Enter]Open [s]Sync [Tab]Next [?]",
            (_, Workspace::Downloads) => "[p]Pause [P]All [r]Retry [c]Clear [Tab] [?]",
            (_, Workspace::Alerts) => "[m]Read [M]All [g]Rules [Tab]Next [?]",
            (_, Workspace::Gateway) => "[a]Key [m]Mode [t]Test [Tab]Next [?]",
            (_, Workspace::Shield) => "[m]Mode [r]IP [t]Test [x]Tor [T]TestAll [?]",
            (_, _) => "[1-0/Tab]Views [:]Jump [L]Lock [?] [q]",
        };
    }

    match (lang, ws) {
        (Lang::Az, Workspace::Profiles) => "[a] Əlavə et  [Enter] Aç  [c] Yoxla  [s] Sinxr  [p] Pauza  [t] Turbo  [/] Axtar  [f] Filtr  [Ctrl+K] Keçid  [?]",
        (Lang::Az, Workspace::Downloads) => "[p] Pauza/Davam  [P] Hamısı  [r] Yenidən  [x] Ləğv  [c] Bitəni Sil  [f] Filtr  [+/-] İşçilər  [Ctrl+K] Keçid  [?]",
        (Lang::Az, Workspace::Alerts) => "[m] Oxunub  [M] Hamısını Oxu  [u] Oxunmamış  [d] Sil  [C] Təmizlə  [g] Qaydalar  [Ctrl+K] Keçid  [?]",
        (Lang::Az, Workspace::Trackers) => "[a] İzləyici Əlavə et  [Space] Aktiv/Pauza  [d] Sil  [Ctrl+K] Keçid  [?]",
        (Lang::Az, Workspace::Gateway) => "[a] Açar  [Space] Pauza  [p] Plan  [z] Sıfırla  [m] Rejim  [u] URL  [t] Test  [S/C/P/O/A] Sahələr  [?]",
        (Lang::Az, Workspace::Shield) => "[m] Rejim  [r] Yeni IP  [t] Test  [x] Tor Başlat/Dayandır  [K] Kill-Sw  [b/B] Körpü  [e/E] Tor Mənbə  [A/W/s/G] Marşrut  [a] Proxy  [T] Hamısını Test  [?]",
        (Lang::Az, Workspace::Account) => "[s] Sessiya Bağla  [x] Ayır  [p] PIN Qur/Dəyiş  [t] Vaxt  [d] PIN Söndür  [L] İndi Kilidlə  [?]",
        (Lang::Az, Workspace::Storage) => "[z] ZIP İxrac  [m] Profili Təmizlə  [l] Logları Sil  [c] Keşi Sil  [o] Artıqları Sil  [?]",
        (Lang::Az, Workspace::Backup) => "[↑/↓] İxrac və ya Bərpa seçin  [Enter] İcra et  [Ctrl+K] Keçid  [?]",
        (Lang::Az, Workspace::System) => "[←/→] Ayarlar / Loglar / Xidmət  [Enter] Düzəliş  [n] Şəbəkə  [w] W+E  [l] Səviyyə  [f] İzlə  [e] İxrac  [?]",

        (Lang::Ru, Workspace::Profiles) => "[a] Добавить  [Enter] Открыть  [c] Проверить  [s] Синхр  [p] Пауза  [t] Турбо  [/] Поиск  [f] Фильтр  [?]",
        (Lang::Ru, Workspace::Downloads) => "[p] Пауза/Пуск  [P] Все  [r] Повтор  [x] Отмена  [c] Очистить  [f] Фильтр  [+/-] Потоки  [?]",
        (Lang::Ru, Workspace::Alerts) => "[m] Прочитано  [M] Все прочит.  [u] Новые  [d] Удалить  [C] Очистить  [g] Правила  [?]",
        (Lang::Ru, Workspace::Trackers) => "[a] Добавить трекер  [Space] Вкл/Выкл  [d] Удалить  [Ctrl+K] Переход  [?]",
        (Lang::Ru, Workspace::Gateway) => "[a] Ключ  [Space] Пауза  [p] Тариф  [z] Сброс  [m] Режим  [u] URL  [t] Тест  [S/C/P/O/A] Области  [?]",
        (Lang::Ru, Workspace::Shield) => "[m] Режим  [r] Новый IP  [t] Тест  [x] Tor  [K] Kill-Sw  [b/B] Мосты  [e/E] Tor Источ.  [A/W/s/G] Маршр.  [a] Прокси  [T] Тест всех  [?]",
        (Lang::Ru, Workspace::Account) => "[s] Сессия  [x] Отвязать  [p] PIN  [t] Таймаут  [d] Откл. PIN  [L] Заблокировать  [?]",
        (Lang::Ru, Workspace::Storage) => "[z] ZIP Экспорт  [m] Очист. профиль  [l] Логи  [c] Кэш  [o] Мусор  [?]",
        (Lang::Ru, Workspace::Backup) => "[↑/↓] Выберите экспорт/импорт  [Enter] Выполнить  [Ctrl+K] Переход  [?]",
        (Lang::Ru, Workspace::System) => "[←/→] Настройки / Логи / Служба  [Enter] Изм.  [n] Сеть  [w] W+E  [l] Уровень  [f] Следить  [e] Экспорт  [?]",

        (Lang::Tr, Workspace::Profiles) => "[a] Ekle  [Enter] Aç  [c] Kontrol  [s] Eşitle  [p] Duraklat  [t] Turbo  [/] Ara  [f] Filtre  [Ctrl+K] Geçiş  [?]",
        (Lang::Tr, Workspace::Downloads) => "[p] Duraklat/Devam  [P] Tümü  [r] Tekrar  [x] İptal  [c] Temizle  [f] Filtre  [+/-] İşçiler  [?]",
        (Lang::Tr, Workspace::Alerts) => "[m] Okundu  [M] Tümünü Oku  [u] Okunmamış  [d] Sil  [C] Temizle  [g] Kurallar  [?]",
        (Lang::Tr, Workspace::Trackers) => "[a] Takipçi Ekle  [Space] Aç/Kapat  [d] Sil  [Ctrl+K] Geçiş  [?]",
        (Lang::Tr, Workspace::Gateway) => "[a] Anahtar  [Space] Duraklat  [p] Plan  [z] Sıfırla  [m] Mod  [u] URL  [t] Test  [S/C/P/O/A] Kapsam  [?]",
        (Lang::Tr, Workspace::Shield) => "[m] Mod  [r] Yeni IP  [t] Test  [x] Tor Başlat/Durdur  [K] Kill-Sw  [b/B] Köprü  [e/E] Tor Kaynak  [A/W/s/G] Rota  [a] Proxy  [T] Tümünü Test  [?]",
        (Lang::Tr, Workspace::Account) => "[s] Oturum Bağla  [x] Ayır  [p] PIN Kur/Değiştir  [t] Süre  [d] PIN Kapat  [L] Kilitle  [?]",
        (Lang::Tr, Workspace::Storage) => "[z] ZIP Dışa Aktar  [m] Profili Temizle  [l] Loglar  [c] Önbellek  [o] Artıklar  [?]",
        (Lang::Tr, Workspace::Backup) => "[↑/↓] Dışa Aktarma veya Geri Yükleme seçin  [Enter] Çalıştır  [Ctrl+K] Geçiş  [?]",
        (Lang::Tr, Workspace::System) => "[←/→] Ayarlar / Loglar / Servis  [Enter] Düzenle  [n] Ağ  [w] W+E  [l] Seviye  [f] Takip  [e] Dışa Aktar  [?]",

        (_, Workspace::Profiles) => "[a] Add  [Enter] Open  [c] Check  [s] Sync  [p] Pause  [t] Turbo  [/] Search  [f] Filter  [Ctrl+K] Jump  [?]",
        (_, Workspace::Downloads) => "[p] Pause/Resume  [P] All  [r] Retry  [x] Cancel  [c] Clear Done  [f] Filter  [+/-] Workers  [Ctrl+K] Jump  [?]",
        (_, Workspace::Alerts) => "[m] Read  [M] All Read  [u] Unread  [d] Delete  [C] Clear  [g] Rules Tree  [Ctrl+K] Jump  [?]",
        (_, Workspace::Trackers) => "[a] Add Tracker  [Space] Toggle  [d] Delete  [Ctrl+K] Jump  [?]",
        (_, Workspace::Gateway) => "[a] Add Key  [Space] Pause  [p] Plan  [z] Reset  [m] Mode  [u] URL  [t] Test  [S/C/P/O/A] Scopes  [?]",
        (_, Workspace::Shield) => "[m] Mode  [r] New IP  [t] Test  [x] Tor Start/Stop  [K] Kill-Sw  [b/B] Bridges  [e/E] Tor Src  [A/W/s/G] Scope  [a] Proxy  [T] Test All  [?]",
        (_, Workspace::Account) => "[s] Link Session  [x] Unlink  [p] Setup/Change PIN  [t] Timeout  [d] Disable PIN  [L] Lock Now  [?]",
        (_, Workspace::Storage) => "[z] Export ZIP  [m] Clean Profile  [l] Clean Logs  [c] Clear Cache  [o] Prune Orphans  [?]",
        (_, Workspace::Backup) => "[↑/↓] Choose Export or Restore Mode  [Enter] Execute  [Ctrl+K] Jump  [?]",
        (_, Workspace::System) => "[←/→] Settings / Logs / Daemon  [Enter] Edit  [n] Net/Proxy  [w] W+E  [l] Level  [f] Follow  [e] Export  [?]",
    }
}

pub(super) fn render_footer(f: &mut Frame, area: Rect, app: &App, bp: Breakpoint) {
    let hints = footer_hints(app.lang, app.workspace, bp == Breakpoint::Compact);
    let text = truncate_display(hints, area.width as usize);
    f.render_widget(Paragraph::new(Span::styled(text, app.palette.style_muted())), area);
}
