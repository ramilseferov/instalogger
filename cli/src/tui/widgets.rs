use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, Clear, Paragraph, Wrap};
use ratatui::Frame;

use crate::config::Lang;
use crate::i18n::{tr, Key};
use crate::output::table::truncate_display;
use crate::theme::Palette;
use crate::tui::app::{Modal, PaletteEntry, Toast, ToastKind};
use crate::tui::layout::centered_rect;

/// Renders a crisp horizontal bar (determinate or animated pulse when active & indeterminate).
pub fn progress_spans(
    palette: &Palette,
    progress: u8,
    width: usize,
    active_indeterminate: bool,
    tick: u64,
) -> Vec<Span<'static>> {
    let w = width.clamp(6, 36);
    if active_indeterminate {
        let pos = (tick as usize) % w;
        let mut spans = Vec::with_capacity(w);
        for i in 0..w {
            let dist = pos.abs_diff(i);
            let (ch, color) = if dist <= 1 {
                (if palette.unicode { "█" } else { "#" }, palette.accent)
            } else if dist == 2 {
                (if palette.unicode { "▓" } else { "=" }, palette.accent)
            } else {
                (if palette.unicode { "░" } else { "-" }, palette.border)
            };
            spans.push(Span::styled(ch.to_string(), Style::default().fg(color)));
        }
        return spans;
    }
    let ratio = (progress.min(100) as f64) / 100.0;
    let filled = (ratio * w as f64).round() as usize;
    let empty = w.saturating_sub(filled);
    let fill_ch = if palette.unicode { "█" } else { "#" };
    let empty_ch = if palette.unicode { "░" } else { "-" };
    let fill_color = if progress >= 100 {
        palette.success
    } else {
        palette.accent
    };
    vec![
        Span::styled(fill_ch.repeat(filled), Style::default().fg(fill_color)),
        Span::styled(empty_ch.repeat(empty), Style::default().fg(palette.border)),
    ]
}

pub fn segmented_bar_spans(
    palette: &Palette,
    segments: &[(u64, ratatui::style::Color)],
    total: u64,
    width: usize,
) -> Vec<Span<'static>> {
    let w = width.clamp(8, 160);
    let block = if palette.unicode { "█" } else { "#" };
    let empty_ch = if palette.unicode { "░" } else { "-" };
    let active_sum: u64 = segments.iter().map(|(b, _)| *b).sum();
    let denom = total.max(active_sum);
    if denom == 0 || active_sum == 0 {
        return vec![Span::styled(
            empty_ch.repeat(w),
            Style::default().fg(palette.border),
        )];
    }

    let target_filled = (((active_sum as f64 / denom as f64) * w as f64).round() as usize).min(w);
    let mut alloc: Vec<(usize, f64, ratatui::style::Color)> = segments
        .iter()
        .filter(|(b, _)| *b > 0)
        .map(|&(bytes, color)| {
            let exact = (bytes as f64 / denom as f64) * w as f64;
            let floor = exact.floor() as usize;
            (floor, exact - floor as f64, color)
        })
        .collect();

    if target_filled >= alloc.len() {
        for item in &mut alloc {
            if item.0 == 0 {
                item.0 = 1;
                item.1 = -1.0;
            }
        }
    }

    let mut assigned: usize = alloc.iter().map(|x| x.0).sum();
    while assigned < target_filled {
        if let Some(best) = alloc.iter_mut().max_by(|a, b| a.1.total_cmp(&b.1)) {
            best.0 += 1;
            best.1 = -1.0;
            assigned += 1;
        } else {
            break;
        }
    }
    while assigned > target_filled {
        if let Some(largest) = alloc.iter_mut().filter(|x| x.0 > 1).max_by_key(|x| x.0) {
            largest.0 -= 1;
            assigned -= 1;
        } else if let Some(any) = alloc.iter_mut().filter(|x| x.0 > 0).max_by_key(|x| x.0) {
            any.0 -= 1;
            assigned -= 1;
        } else {
            break;
        }
    }

    let mut spans = Vec::new();
    for (cells, _, color) in alloc {
        if cells > 0 {
            spans.push(Span::styled(block.repeat(cells), Style::default().fg(color)));
        }
    }
    if assigned < w {
        spans.push(Span::styled(
            empty_ch.repeat(w - assigned),
            Style::default().fg(palette.border),
        ));
    }
    spans
}

pub fn render_modal(
    f: &mut Frame,
    area: Rect,
    palette: &Palette,
    lang: Lang,
    modal: &Modal,
    palette_matches: &[PaletteEntry],
) {
    match modal {
        Modal::Input {
            title,
            hint,
            value,
            masked,
            ..
        } => {
            let rect = centered_rect(72, 8, area);
            f.render_widget(Clear, rect);
            let display_val = if *masked {
                "•".repeat(value.chars().count())
            } else {
                value.clone()
            };
            let cursor = if palette.unicode { "▌" } else { "_" };
            let lines = vec![
                Line::from(Span::styled(hint.clone(), palette.style_muted())),
                Line::from(""),
                Line::from(vec![
                    Span::styled("> ", palette.style_accent()),
                    Span::styled(display_val, Style::default().fg(palette.text_primary)),
                    Span::styled(cursor, palette.style_accent()),
                ]),
                Line::from(""),
                Line::from(Span::styled(
                    tr(lang, Key::ModalSaveCancel),
                    palette.style_muted(),
                )),
            ];
            let p = Paragraph::new(lines)
                .style(Style::default().bg(palette.bg_surface))
                .block(
                    Block::default()
                        .borders(Borders::ALL)
                        .border_style(palette.style_border(true))
                        .style(Style::default().bg(palette.bg_surface))
                        .title(format!(" {} ", title)),
                )
                .wrap(Wrap { trim: false });
            f.render_widget(p, rect);
        }
        Modal::Confirm {
            title, message, ..
        } => {
            let rect = centered_rect(68, 7, area);
            f.render_widget(Clear, rect);
            let lines = vec![
                Line::from(Span::styled(
                    message.clone(),
                    Style::default().fg(palette.text_primary),
                )),
                Line::from(""),
                Line::from(Span::styled(
                    tr(lang, Key::ConfirmYesNo),
                    Style::default()
                        .fg(palette.warning)
                        .add_modifier(Modifier::BOLD),
                )),
            ];
            let p = Paragraph::new(lines)
                .block(
                    Block::default()
                        .borders(Borders::ALL)
                        .border_style(Style::default().fg(palette.warning))
                        .title(format!(" {} ", title)),
                )
                .wrap(Wrap { trim: false });
            f.render_widget(p, rect);
        }
        Modal::CommandPalette { query, selected } => {
            let h = (palette_matches.len().min(9) as u16) + 5;
            let rect = centered_rect(76, h.max(7), area);
            f.render_widget(Clear, rect);
            let mut lines = Vec::new();
            let q_disp = if query.is_empty() {
                Span::styled(tr(lang, Key::CmdPalettePlaceholder), palette.style_muted())
            } else {
                Span::styled(query.clone(), Style::default().fg(palette.text_primary))
            };
            lines.push(Line::from(vec![
                Span::styled(": ", palette.style_accent()),
                q_disp,
            ]));
            let rule_w = rect.width.saturating_sub(2) as usize;
            let rule = if palette.unicode { "─" } else { "-" };
            lines.push(Line::from(Span::styled(
                rule.repeat(rule_w),
                palette.style_muted(),
            )));
            for (idx, entry) in palette_matches.iter().take(9).enumerate() {
                let is_sel = idx == *selected;
                let style = if is_sel {
                    palette.style_selected()
                } else {
                    Style::default().fg(palette.text_primary)
                };
                let label = truncate_display(
                    &format!("{}  {}", entry.label, entry.detail),
                    rule_w.saturating_sub(2),
                );
                lines.push(Line::from(Span::styled(format!(" {}", label), style)));
            }
            if palette_matches.is_empty() {
                lines.push(Line::from(Span::styled(
                    format!(" {}", tr(lang, Key::CmdPaletteEmpty)),
                    palette.style_muted(),
                )));
            }
            let p = Paragraph::new(lines).block(
                Block::default()
                    .borders(Borders::ALL)
                    .border_style(palette.style_border(true))
                    .title(format!(" {} ", tr(lang, Key::CmdPaletteTitle))),
            );
            f.render_widget(p, rect);
        }
        Modal::MediaViewer(state) => {
            crate::tui::media_viewer::render_media_viewer_modal(f, area, palette, lang, state);
        }
        Modal::AccountCard(state) => {
            render_account_card_modal(f, area, palette, lang, state);
        }
        Modal::DetailViewer {
            title,
            lines,
            scroll,
        } => {
            let pct_w = if area.width >= 80 { 78 } else { 94 };
            let h = (lines.len() as u16 + 5).clamp(9, area.height.saturating_sub(2).max(9));
            let rect = centered_rect(pct_w, h, area);
            f.render_widget(Clear, rect);
            let outer = Block::default()
                .borders(Borders::ALL)
                .border_style(palette.style_border(true))
                .style(Style::default().bg(palette.bg_surface))
                .title(format!(" {} ", title));
            let inner = outer.inner(rect);
            f.render_widget(outer, rect);

            let body_lines: Vec<Line> = lines
                .iter()
                .map(|l| {
                    Line::from(Span::styled(
                        crate::output::table::sanitize_tui_text(l),
                        Style::default().fg(palette.text_primary),
                    ))
                })
                .collect();
            let v = ratatui::layout::Layout::default()
                .direction(ratatui::layout::Direction::Vertical)
                .constraints([
                    ratatui::layout::Constraint::Min(3),
                    ratatui::layout::Constraint::Length(1),
                ])
                .split(inner);
            f.render_widget(
                Paragraph::new(body_lines)
                    .wrap(Wrap { trim: false })
                    .scroll((*scroll, 0)),
                v[0],
            );
            f.render_widget(
                Paragraph::new(Span::styled(
                    tr(lang, Key::ModalScrollClose),
                    palette.style_muted(),
                )),
                v[1],
            );
        }
        Modal::PostPicker {
            items, selected, ..
        } => {
            let pct_w = if area.width >= 80 { 76 } else { 94 };
            let h = (items.len().min(12) as u16 + 5).clamp(8, area.height.saturating_sub(2).max(8));
            let rect = centered_rect(pct_w, h, area);
            f.render_widget(Clear, rect);
            let outer = Block::default()
                .borders(Borders::ALL)
                .border_style(palette.style_border(true))
                .style(Style::default().bg(palette.bg_surface))
                .title(format!(" {} ", tr(lang, Key::ModalSelectPost)));
            let inner = outer.inner(rect);
            f.render_widget(outer, rect);

            let v = ratatui::layout::Layout::default()
                .direction(ratatui::layout::Direction::Vertical)
                .constraints([
                    ratatui::layout::Constraint::Min(3),
                    ratatui::layout::Constraint::Length(1),
                ])
                .split(inner);

            let list_items: Vec<ratatui::widgets::ListItem> = items
                .iter()
                .map(|(_, label)| {
                    ratatui::widgets::ListItem::new(Line::from(format!(
                        " {}",
                        truncate_display(label, v[0].width.saturating_sub(3) as usize)
                    )))
                })
                .collect();
            let mut st = ratatui::widgets::ListState::default();
            if !list_items.is_empty() {
                st.select(Some((*selected).min(list_items.len() - 1)));
            }
            f.render_stateful_widget(
                ratatui::widgets::List::new(list_items).highlight_style(palette.style_selected()),
                v[0],
                &mut st,
            );
            f.render_widget(
                Paragraph::new(Span::styled(
                    tr(lang, Key::ModalSelectPostHint),
                    palette.style_muted(),
                )),
                v[1],
            );
        }
        Modal::Help => {
            let rect = centered_rect(78, 18, area);
            f.render_widget(Clear, rect);
            let shortcuts: [(&str, &str); 12] = match lang {
                Lang::Az => [
                    ("1 - 0 / Tab", "Bölmələr arası keçid (Profillər, Endirmələr, Qalxan, ...)"),
                    ("j / k / ↑ / ↓", "Siyahıda hərəkət · g/G baş/son · Enter aç/düzəliş"),
                    ("Ctrl+K / :", "Sürətli Keçid (Command Palette)"),
                    ("/", "Cari siyahıda axtarış və filtr"),
                    ("i", "Sağ İnspektor panelini aç/gizlət"),
                    ("L", "Paneli dərhal PIN ilə kilidlə"),
                    ("R", "Cari ekranı arxa plan xidmətindən yenilə"),
                    ("Profillər", "[a] Əlavə · [c] Yoxla · [s] Sinxr · [p] Pauza · [t] Turbo · [d] Sil"),
                    ("Endirmələr", "[p] Pauza · [P] Hamısı · [r] Yenidən · [x] Ləğv · [c] Bitəni Sil"),
                    ("Şəbəkə Qalxanı", "[m] Rejim · [r] Yeni IP · [t] Test · [x] Tor · [T] Hamısını Test"),
                    ("Canlı Loglar", "[n] Şəbəkə/Proxy · [w] W+E · [l] Səviyyə · [f] İzlə · [e] İxrac"),
                    ("q  /  Esc", "Dialoqu bağla / Geri / Çıxış"),
                ],
                Lang::Ru => [
                    ("1 - 0 / Tab", "Переключение разделов (Профили, Загрузки, Щит, ...)"),
                    ("j / k / ↑ / ↓", "Навигация · g/G начало/конец · Enter открыть"),
                    ("Ctrl+K / :", "Быстрый переход (Command Palette)"),
                    ("/", "Поиск и фильтр по списку"),
                    ("i", "Показать / скрыть правый инспектор"),
                    ("L", "Заблокировать панель по PIN"),
                    ("R", "Обновить данные текущей вкладки"),
                    ("Профили", "[a] Доб. · [c] Пров. · [s] Синхр · [p] Пауза · [t] Турбо · [d] Удал."),
                    ("Загрузки", "[p] Пауза · [P] Все · [r] Повтор · [x] Отмена · [c] Очистить"),
                    ("Сетевой Щит", "[m] Режим · [r] Новый IP · [t] Тест · [x] Tor · [T] Тест всех"),
                    ("Живые логи", "[n] Сеть/Прокси · [w] W+E · [l] Уровень · [f] Следить · [e] Экспорт"),
                    ("q  /  Esc", "Закрыть окно / Назад / Выход"),
                ],
                Lang::Tr => [
                    ("1 - 0 / Tab", "Ekranlar arası geçiş (Profiller, İndirmeler, Kalkan, ...)"),
                    ("j / k / ↑ / ↓", "Seçimi hareket ettir · g/G baş/son · Enter aç/düzenle"),
                    ("Ctrl+K / :", "Hızlı Geçiş Komut Paleti"),
                    ("/", "Mevcut listede ara / filtrele"),
                    ("i", "Sağ denetçi panelini aç/kapat"),
                    ("L", "Paneli PIN ile hemen kilitle"),
                    ("R", "Mevcut ekranı yenile"),
                    ("Profiller", "[a] Ekle · [c] Kontrol · [s] Eşitle · [p] Duraklat · [t] Turbo · [d] Sil"),
                    ("İndirmeler", "[p] Duraklat · [P] Tümü · [r] Tekrar · [x] İptal · [c] Temizle"),
                    ("Ağ Kalkanı", "[m] Mod · [r] Yeni IP · [t] Test · [x] Tor · [T] Tümünü Test"),
                    ("Canlı Loglar", "[n] Ağ/Proxy · [w] W+E · [l] Seviye · [f] Takip · [e] Dışa Aktar"),
                    ("q  /  Esc", "Pencereyi kapat / Geri / Çıkış"),
                ],
                Lang::En => [
                    ("1 - 0 / Tab", "Switch workspaces (Profiles, Downloads, Shield, ...)"),
                    ("j / k / ↑ / ↓", "Move selection · g/G top/bottom · Enter open/edit"),
                    ("Ctrl+K / :", "Open Quick Jump Command Palette"),
                    ("/", "Filter / search current list"),
                    ("i", "Toggle right contextual inspector (Wide terminals)"),
                    ("L", "Lock dashboard immediately (when PIN is active)"),
                    ("R", "Refresh current view from background service"),
                    ("Profiles", "[a] Add · [c] Check · [s] Sync · [p] Pause · [t] Turbo · [d] Remove"),
                    ("Downloads", "[p] Pause/Resume · [P] All · [r] Retry · [x] Cancel · [c] Clear"),
                    ("Shield", "[m] Mode · [r] New IP · [t] Test · [x] Tor · [T] Test All Proxies"),
                    ("Live Logs", "[n] Net/Proxy · [w] W+E · [l] Level · [f] Follow · [e] Export"),
                    ("q  /  Esc", "Close dialog / Back / Quit"),
                ],
            };
            let mut lines = Vec::new();
            for (k, desc) in shortcuts {
                lines.push(Line::from(vec![
                    Span::styled(format!(" {:<14} ", k), palette.style_accent()),
                    Span::styled(desc, Style::default().fg(palette.text_primary)),
                ]));
            }
            let p = Paragraph::new(lines)
                .block(
                    Block::default()
                        .borders(Borders::ALL)
                        .border_style(palette.style_border(true))
                        .title(format!(" {} ", tr(lang, Key::HelpTitle))),
                )
                .wrap(Wrap { trim: false });
            f.render_widget(p, rect);
        }
    }
}

pub fn render_toast(f: &mut Frame, area: Rect, palette: &Palette, toast: &Toast) {
    let color = match toast.kind {
        ToastKind::Ok => palette.success,
        ToastKind::Warn => palette.warning,
        ToastKind::Err => palette.danger,
        ToastKind::Info => palette.accent,
    };
    let max_w = area.width.saturating_sub(4).min(54).max(20);
    let text = truncate_display(&toast.message, max_w.saturating_sub(4) as usize);
    let w = (text.chars().count() as u16 + 4).clamp(16, max_w);
    let x = area.x + area.width.saturating_sub(w + 1);
    let y = area.y + area.height.saturating_sub(4).max(1);
    let rect = Rect::new(x, y, w, 3.min(area.height));
    f.render_widget(Clear, rect);
    let p = Paragraph::new(Line::from(Span::styled(
        format!(" {}", text),
        Style::default().fg(color).add_modifier(Modifier::BOLD),
    )))
    .block(
        Block::default()
            .borders(Borders::ALL)
            .border_style(Style::default().fg(color)),
    );
    f.render_widget(p, rect);
}

fn render_account_card_modal(
    f: &mut Frame,
    area: Rect,
    palette: &Palette,
    lang: Lang,
    state: &crate::tui::app::AccountCardState,
) {
    use ratatui::layout::{Alignment, Constraint, Direction, Layout};
    use ratatui::widgets::Padding;

    let t = &state.target;
    let qr_h = state.qr_lines.len() as u16;
    let qr_w = state
        .qr_lines
        .first()
        .map(|l| l.width() as u16)
        .unwrap_or(28);

    let wide = area.width >= (qr_w + 40).max(74) && area.height >= (qr_h + 6).max(19);
    let card_h = if wide {
        (qr_h + 6).clamp(18, area.height.saturating_sub(2).max(18))
    } else {
        (qr_h + 15).clamp(16, area.height.saturating_sub(2).max(16))
    };
    let card_w_pct = if area.width >= 96 { 80 } else { 94 };
    let rect = centered_rect(card_w_pct, card_h, area);
    f.render_widget(Clear, rect);

    let title_label = match lang {
        Lang::Az => format!(" Hesab Kartı · @{} ", t.username),
        Lang::Tr => format!(" Hesap Kartı · @{} ", t.username),
        Lang::Ru => format!(" Карточка аккаунта · @{} ", t.username),
        Lang::En => format!(" Account Card · @{} ", t.username),
    };
    let outer = Block::default()
        .borders(Borders::ALL)
        .border_style(palette.style_border(true))
        .style(Style::default().bg(palette.bg_surface))
        .padding(Padding::new(1, 1, 0, 0))
        .title(Span::styled(
            title_label,
            Style::default()
                .fg(palette.text_primary)
                .add_modifier(Modifier::BOLD),
        ));
    let inner = outer.inner(rect);
    f.render_widget(outer, rect);

    let shell = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Min(5), Constraint::Length(1)])
        .split(inner);

    let verified_mark = if t.is_verified { " ✓" } else { "" };
    let display_name = if t.full_name.trim().is_empty() {
        t.username.clone()
    } else {
        t.full_name.trim().to_string()
    };
    let privacy_lbl = if t.is_private {
        tr(lang, Key::Private)
    } else {
        tr(lang, Key::Public)
    };
    let (lbl_joined, lbl_country, lbl_bio, lbl_loading, footer_txt) = match lang {
        Lang::Az => (
            "Yaradılma tarixi",
            "Yerləşdiyi ölkə",
            "Bio",
            "Məlumat yüklənir...",
            "[r] Yenilə   [Esc / v] Bağla",
        ),
        Lang::Tr => (
            "Katılma tarihi",
            "Ülke",
            "Biyografi",
            "Yükleniyor...",
            "[r] Yenile   [Esc / v] Kapat",
        ),
        Lang::Ru => (
            "Дата создания",
            "Страна",
            "О себе",
            "Загрузка...",
            "[r] Обновить   [Esc / v] Закрыть",
        ),
        Lang::En => (
            "Date joined",
            "Country",
            "Bio",
            "Loading...",
            "[r] Refresh   [Esc / v] Close",
        ),
    };

    let joined_val = match t.account_joined_date.as_deref() {
        Some(v) if !v.trim().is_empty() => v.trim().to_string(),
        _ if state.loading => lbl_loading.to_string(),
        _ => "—".to_string(),
    };
    let country_val = match t.account_country.as_deref() {
        Some(v) if !v.trim().is_empty() => v.trim().to_string(),
        _ if state.loading => lbl_loading.to_string(),
        _ => "—".to_string(),
    };

    let mut info_lines = vec![
        Line::from(vec![
            Span::styled(
                crate::output::table::sanitize_tui_text(&display_name),
                Style::default()
                    .fg(palette.text_primary)
                    .add_modifier(Modifier::BOLD),
            ),
            Span::styled(
                verified_mark,
                Style::default()
                    .fg(palette.accent)
                    .add_modifier(Modifier::BOLD),
            ),
        ]),
        Line::from(vec![
            Span::styled(format!("@{}", t.username), palette.style_accent()),
            Span::raw("  ·  "),
            Span::styled(privacy_lbl, palette.style_muted()),
        ]),
        Line::from(""),
        Line::from(vec![
            Span::styled(
                format!("{} ", crate::output::format_count(t.followers_count)),
                Style::default()
                    .fg(palette.text_primary)
                    .add_modifier(Modifier::BOLD),
            ),
            Span::styled(format!("{}   ", tr(lang, Key::LblFollowers)), palette.style_muted()),
            Span::styled(
                format!("{} ", crate::output::format_count(t.following_count)),
                Style::default()
                    .fg(palette.text_primary)
                    .add_modifier(Modifier::BOLD),
            ),
            Span::styled(format!("{}   ", tr(lang, Key::LblFollowing)), palette.style_muted()),
            Span::styled(
                format!("{} ", crate::output::format_count(t.media_count)),
                Style::default()
                    .fg(palette.text_primary)
                    .add_modifier(Modifier::BOLD),
            ),
            Span::styled(tr(lang, Key::LblPosts), palette.style_muted()),
        ]),
        Line::from(""),
        Line::from(vec![
            Span::styled(format!("{}: ", lbl_joined), palette.style_muted()),
            Span::styled(
                joined_val,
                Style::default()
                    .fg(palette.text_primary)
                    .add_modifier(Modifier::BOLD),
            ),
        ]),
        Line::from(vec![
            Span::styled(format!("{}: ", lbl_country), palette.style_muted()),
            Span::styled(
                country_val,
                Style::default()
                    .fg(palette.text_primary)
                    .add_modifier(Modifier::BOLD),
            ),
        ]),
        Line::from(vec![
            Span::styled("URL: ", palette.style_muted()),
            Span::styled(
                format!("instagram.com/{}", t.username),
                palette.style_accent(),
            ),
        ]),
    ];

    let clean_bio = crate::output::table::sanitize_tui_text(t.biography.trim());
    if !clean_bio.is_empty() {
        info_lines.push(Line::from(""));
        info_lines.push(Line::from(Span::styled(lbl_bio, palette.style_muted())));
        for bio_line in clean_bio.lines().take(5) {
            info_lines.push(Line::from(Span::styled(
                bio_line.to_string(),
                Style::default().fg(palette.text_primary),
            )));
        }
    }

    if let Some(ref err) = state.error {
        if !err.trim().is_empty() {
            info_lines.push(Line::from(""));
            info_lines.push(Line::from(Span::styled(
                truncate_display(err, 54),
                Style::default().fg(palette.warning),
            )));
        }
    }

    if wide {
        let cols = Layout::default()
            .direction(Direction::Horizontal)
            .constraints([Constraint::Length(qr_w + 4), Constraint::Min(28)])
            .split(shell[0]);
        let mut qr_display = state.qr_lines.clone();
        qr_display.push(Line::from(Span::styled(
            format!("@{}", t.username),
            palette.style_muted(),
        )));
        f.render_widget(
            Paragraph::new(qr_display).alignment(Alignment::Center),
            cols[0],
        );
        f.render_widget(
            Paragraph::new(info_lines)
                .block(Block::default().padding(Padding::new(1, 0, 0, 0)))
                .wrap(Wrap { trim: true }),
            cols[1],
        );
    } else {
        let rows = Layout::default()
            .direction(Direction::Vertical)
            .constraints([Constraint::Length(10), Constraint::Min(4)])
            .split(shell[0]);
        f.render_widget(
            Paragraph::new(info_lines).wrap(Wrap { trim: true }),
            rows[0],
        );
        f.render_widget(
            Paragraph::new(state.qr_lines.clone()).alignment(Alignment::Center),
            rows[1],
        );
    }

    f.render_widget(
        Paragraph::new(Line::from(Span::styled(footer_txt, palette.style_muted())))
            .alignment(Alignment::Center),
        shell[1],
    );
}
