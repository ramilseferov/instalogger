use image::imageops::FilterType;
use image::{GenericImageView, RgbImage};
use ratatui::layout::{Alignment, Constraint, Direction, Layout, Rect};
use ratatui::style::{Color, Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, Clear, Paragraph, Wrap};
use ratatui::Frame;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};

use crate::config::Lang;
use crate::i18n::{loc, t_download_status, tr, Key};
use crate::output::table::truncate_display;
use crate::output::{format_bytes, format_relative_time};
use crate::theme::Palette;
use crate::tui::layout::centered_rect;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MediaViewerKind {
    Media,
    Avatar,
    Repost,
}

#[derive(Debug, Clone)]
pub struct MediaSlide {
    pub label: String,
    pub media_type: String,
    pub relative_path: String,
    pub file_size_bytes: u64,
    #[allow(dead_code)]
    pub cdn_url: String,
}

#[derive(Debug, Clone)]
pub struct MediaViewerState {
    pub kind: MediaViewerKind,
    pub target_id: String,
    pub target_username: String,
    pub item_id: String,
    pub shortcode: Option<String>,
    pub title: String,
    pub media_type: String,
    pub caption: String,
    pub status: String,
    pub is_vanished: bool,
    pub posted_at: String,
    pub slides: Vec<MediaSlide>,
    pub slide_idx: usize,
    pub preview_lines: Vec<Line<'static>>,
    pub preview_loading: bool,
    pub preview_error: Option<String>,
    pub image_dims: Option<(u32, u32)>,
    pub resolved_local_path: Option<PathBuf>,
    pub cached_bytes: Option<Vec<u8>>,
}

impl MediaViewerState {
    pub fn current_slide(&self) -> Option<&MediaSlide> {
        self.slides.get(self.slide_idx).or_else(|| self.slides.first())
    }

    pub fn is_current_video(&self) -> bool {
        let mt = self
            .current_slide()
            .map(|s| s.media_type.as_str())
            .unwrap_or(self.media_type.as_str());
        let path = self
            .current_slide()
            .map(|s| s.relative_path.as_str())
            .unwrap_or("");
        is_video_hint(mt, path)
    }
}

pub fn is_video_hint(media_type: &str, path: &str) -> bool {
    let mt = media_type.to_ascii_lowercase();
    let p = path.to_ascii_lowercase();
    p.ends_with(".mp4")
        || p.ends_with(".mov")
        || p.ends_with(".webm")
        || p.ends_with(".mkv")
        || (mt.contains("video")
            && !p.ends_with(".jpg")
            && !p.ends_with(".jpeg")
            && !p.ends_with(".png")
            && !p.ends_with(".webp"))
}

pub fn find_local_archive_file(relative_path: &str) -> Option<PathBuf> {
    let raw = relative_path.trim();
    if raw.is_empty() {
        return None;
    }
    let clean = raw
        .trim_start_matches('/')
        .trim_start_matches("archives/")
        .trim_start_matches('/');
    if clean.is_empty() || clean.contains("..") {
        return None;
    }

    let mut candidates = Vec::new();
    if let Ok(env_dir) = std::env::var("INSTALOGGER_ARCHIVES_DIR") {
        if !env_dir.trim().is_empty() {
            candidates.push(PathBuf::from(env_dir.trim()).join(clean));
        }
    }
    if let Ok(home) = std::env::var("HOME") {
        candidates.push(
            PathBuf::from(&home)
                .join(".instalogger")
                .join("vault")
                .join("archives")
                .join(clean),
        );
        candidates.push(PathBuf::from(&home).join(".instalogger").join("archives").join(clean));
    }
    candidates.push(PathBuf::from("archives").join(clean));
    if let Ok(cwd) = std::env::current_dir() {
        candidates.push(cwd.join("archives").join(clean));
    }
    if raw.starts_with('/') {
        let abs = PathBuf::from(raw);
        if abs.exists() && abs.is_file() {
            return Some(abs);
        }
    }

    candidates.into_iter().find(|p| p.exists() && p.is_file())
}

fn decode_and_scale(
    bytes: &[u8],
    max_cols: u16,
    max_rows: u16,
    col_cap: u16,
    row_cap: u16,
    unicode: bool,
) -> Result<(RgbImage, (u32, u32)), String> {
    let img = image::load_from_memory(bytes).map_err(|e| format!("Image decode failed: {}", e))?;
    let (orig_w, orig_h) = img.dimensions();
    if orig_w == 0 || orig_h == 0 {
        return Err("Empty image dimensions".to_string());
    }
    let cols = max_cols.clamp(12, col_cap) as u32;
    let rows = max_rows.clamp(6, row_cap) as u32;
    let max_px_h = if unicode { rows * 2 } else { rows };
    let scale = (cols as f64 / orig_w as f64)
        .min(max_px_h as f64 / orig_h as f64)
        .min(1.0);
    let target_w = ((orig_w as f64 * scale).round() as u32).clamp(4, cols);
    let target_h = ((orig_h as f64 * scale).round() as u32)
        .clamp(if unicode { 2 } else { 1 }, max_px_h);
    let resized = img
        .resize_exact(target_w, target_h, FilterType::Triangle)
        .to_rgb8();
    Ok((resized, (orig_w, orig_h)))
}

fn luminance_glyph(pixel: [u8; 3]) -> char {
    const RAMP: &[u8] = b" .:-=+*#%@";
    let lum =
        (0.299 * pixel[0] as f64 + 0.587 * pixel[1] as f64 + 0.114 * pixel[2] as f64) / 255.0;
    let idx = ((lum * (RAMP.len() - 1) as f64).round() as usize).min(RAMP.len() - 1);
    RAMP[idx] as char
}

pub fn render_image_preview(
    bytes: &[u8],
    max_cols: u16,
    max_rows: u16,
    unicode: bool,
    truecolor: bool,
) -> Result<(Vec<Line<'static>>, (u32, u32)), String> {
    let (resized, dims) = decode_and_scale(bytes, max_cols, max_rows, 76, 32, unicode)?;
    let (target_w, target_h) = resized.dimensions();
    let mut lines = Vec::new();

    if unicode {
        let mut y = 0u32;
        while y < target_h {
            let mut spans = Vec::with_capacity(target_w as usize);
            for x in 0..target_w {
                let top = resized.get_pixel(x, y).0;
                let bot = if y + 1 < target_h {
                    resized.get_pixel(x, y + 1).0
                } else {
                    top
                };
                let (fg, bg) = if truecolor {
                    (Color::Rgb(top[0], top[1], top[2]), Color::Rgb(bot[0], bot[1], bot[2]))
                } else {
                    (
                        rgb_to_ansi256(top[0], top[1], top[2]),
                        rgb_to_ansi256(bot[0], bot[1], bot[2]),
                    )
                };
                spans.push(Span::styled("▀", Style::default().fg(fg).bg(bg)));
            }
            lines.push(Line::from(spans));
            y += 2;
        }
    } else {
        for y in 0..target_h {
            let mut row = String::with_capacity(target_w as usize);
            for x in 0..target_w {
                row.push(luminance_glyph(resized.get_pixel(x, y).0));
            }
            lines.push(Line::from(row));
        }
    }

    Ok((lines, dims))
}

pub fn render_image_ansi(
    bytes: &[u8],
    max_cols: u16,
    max_rows: u16,
    unicode: bool,
    truecolor: bool,
) -> Result<(String, (u32, u32)), String> {
    let (resized, dims) = decode_and_scale(bytes, max_cols, max_rows, 72, 26, unicode)?;
    let (target_w, target_h) = resized.dimensions();
    let mut out = String::new();

    if unicode && truecolor {
        let mut y = 0u32;
        while y < target_h {
            out.push_str("  ");
            for x in 0..target_w {
                let t = resized.get_pixel(x, y).0;
                let b = if y + 1 < target_h {
                    resized.get_pixel(x, y + 1).0
                } else {
                    t
                };
                out.push_str(&format!(
                    "\x1b[38;2;{};{};{};48;2;{};{};{}m▀",
                    t[0], t[1], t[2], b[0], b[1], b[2]
                ));
            }
            out.push_str("\x1b[0m\n");
            y += 2;
        }
    } else {
        for y in 0..target_h {
            out.push_str("  ");
            for x in 0..target_w {
                out.push(luminance_glyph(resized.get_pixel(x, y).0));
            }
            out.push('\n');
        }
    }

    Ok((out, dims))
}

fn rgb_to_ansi256(r: u8, g: u8, b: u8) -> Color {
    let r6 = (r as u16 * 5 / 255) as u8;
    let g6 = (g as u16 * 5 / 255) as u8;
    let b6 = (b as u16 * 5 / 255) as u8;
    Color::Indexed(16 + 36 * r6 + 6 * g6 + b6)
}

pub fn open_in_native_viewer(
    local_path: Option<&Path>,
    bytes: Option<&[u8]>,
    filename_hint: &str,
) -> Result<String, String> {
    let safe_name: String = filename_hint
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || c == '.' || c == '_' || c == '-' {
                c
            } else {
                '_'
            }
        })
        .collect();
    let safe_name = if safe_name.trim_matches('_').is_empty() {
        "instalogger_media.bin".to_string()
    } else {
        safe_name
    };

    let target_path = if let Some(raw_bytes) = bytes {
        let dir = std::env::temp_dir().join("instalogger_viewer");
        let _ = std::fs::create_dir_all(&dir);
        let dest = dir.join(&safe_name);
        std::fs::write(&dest, raw_bytes)
            .map_err(|e| format!("Failed writing temp preview: {}", e))?;
        dest
    } else if let Some(lp) = local_path {
        if !lp.exists() {
            return Err("Archived file does not exist locally".to_string());
        }
        lp.to_path_buf()
    } else {
        return Err("No local file or downloaded bytes available".to_string());
    };

    let openers: &[&str] = if cfg!(target_os = "macos") {
        &["open"]
    } else if cfg!(target_os = "windows") {
        &["cmd"]
    } else {
        &["termux-open", "xdg-open", "open"]
    };

    for opener in openers {
        let mut cmd = if *opener == "cmd" {
            let mut c = Command::new("cmd");
            c.args(["/C", "start", ""]).arg(&target_path);
            c
        } else {
            let mut c = Command::new(opener);
            c.arg(&target_path);
            c
        };
        cmd.stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null());
        if cmd.spawn().is_ok() {
            return Ok(format!("Opened with {} ({})", opener, target_path.display()));
        }
    }

    Err(format!(
        "No external opener found (saved at {})",
        target_path.display()
    ))
}

pub fn render_media_viewer_modal(
    f: &mut Frame,
    area: Rect,
    palette: &Palette,
    lang: Lang,
    state: &MediaViewerState,
) {
    let pct_w = if area.width >= 90 { 88 } else { 96 };
    let height = area.height.saturating_sub(2).clamp(12, 34);
    let rect = centered_rect(pct_w, height, area);
    f.render_widget(Clear, rect);

    let slide_str = if state.slides.len() > 1 {
        format!(" [{}/{}]", state.slide_idx + 1, state.slides.len())
    } else {
        String::new()
    };
    let vanish_badge = if state.is_vanished {
        format!(" · {}", tr(lang, Key::LblVanished).to_uppercase())
    } else {
        String::new()
    };
    let title = format!(" {} · @{}{}{} ", state.title, state.target_username, slide_str, vanish_badge);

    let outer = Block::default()
        .borders(Borders::ALL)
        .border_style(if state.is_vanished {
            Style::default().fg(palette.danger)
        } else {
            palette.style_border(true)
        })
        .style(Style::default().bg(palette.bg_surface))
        .title(title);
    let inner = outer.inner(rect);
    f.render_widget(outer, rect);

    if inner.height < 5 || inner.width < 20 {
        return;
    }

    let rows = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Min(4), Constraint::Length(1)])
        .split(inner);

    let (preview_area, meta_area) = if rows[0].width >= 68 {
        let cols = Layout::default()
            .direction(Direction::Horizontal)
            .constraints([Constraint::Percentage(56), Constraint::Percentage(44)])
            .split(rows[0]);
        (cols[0], cols[1])
    } else {
        let v = Layout::default()
            .direction(Direction::Vertical)
            .constraints([Constraint::Percentage(58), Constraint::Percentage(42)])
            .split(rows[0]);
        (v[0], v[1])
    };

    render_preview_pane(f, preview_area, palette, lang, state);
    render_meta_pane(f, meta_area, palette, lang, state);

    let mut actions = vec![loc(
        lang,
        "[o] Proqramda Aç",
        "[o] Open Native",
        "[o] Открыть",
        "[o] Harici Aç",
    )];
    if state.slides.len() > 1 {
        actions.push(loc(lang, "[←/→] Slayd", "[←/→] Slide", "[←/→] Слайд", "[←/→] Slayt"));
    }
    if state.shortcode.is_some() {
        actions.push(loc(
            lang,
            "[c] Şərhlər",
            "[c] Comments",
            "[c] Комменты",
            "[c] Yorumlar",
        ));
    }
    if matches!(state.kind, MediaViewerKind::Media | MediaViewerKind::Avatar) {
        actions.push(loc(lang, "[d] Sil", "[d] Delete", "[d] Удалить", "[d] Sil"));
    }
    actions.push(loc(lang, "[Esc] Bağla", "[Esc] Close", "[Esc] Закрыть", "[Esc] Kapat"));
    let footer_txt = truncate_display(&actions.join("   "), rows[1].width as usize);
    f.render_widget(
        Paragraph::new(Span::styled(format!(" {}", footer_txt), palette.style_muted())),
        rows[1],
    );
}

fn render_preview_pane(
    f: &mut Frame,
    area: Rect,
    palette: &Palette,
    lang: Lang,
    state: &MediaViewerState,
) {
    let preview_title = if state.is_current_video() {
        loc(lang, " Video Media ", " Video Media ", " Видео медиа ", " Video Medya ")
    } else {
        loc(lang, " Vizual Önizləmə ", " Visual Preview ", " Предпросмотр ", " Görsel Önizleme ")
    };
    let preview_block = Block::default()
        .borders(Borders::ALL)
        .border_style(palette.style_border(false))
        .title(preview_title);
    let preview_inner = preview_block.inner(area);
    f.render_widget(preview_block, area);

    if state.preview_loading {
        f.render_widget(
            Paragraph::new(format!(
                "\n  {}",
                loc(
                    lang,
                    "Önizləmə yüklənir...",
                    "Loading preview...",
                    "Загрузка предпросмотра...",
                    "Önizleme yükleniyor...",
                )
            ))
            .alignment(Alignment::Center)
            .style(palette.style_muted()),
            preview_inner,
        );
    } else if state.is_current_video() && state.preview_lines.is_empty() {
        let cur = state.current_slide();
        let size_s = cur
            .map(|s| format_bytes(s.file_size_bytes))
            .unwrap_or_else(|| "-".into());
        let fname = cur
            .map(|s| s.relative_path.rsplit('/').next().unwrap_or(&s.relative_path))
            .unwrap_or("-");
        let play_icon = if palette.unicode {
            loc(lang, "▶ VİDEO ARXİV", "▶ VIDEO ARCHIVE", "▶ ВИДЕО АРХИВ", "▶ VİDEO ARŞİV")
        } else {
            loc(lang, "[>] VİDEO ARXİV", "[>] VIDEO ARCHIVE", "[>] ВИДЕО АРХИВ", "[>] VİDEO ARŞİV")
        };
        let v_lines = vec![
            Line::from(""),
            Line::from(Span::styled(
                play_icon,
                Style::default()
                    .fg(palette.accent)
                    .add_modifier(Modifier::BOLD),
            )),
            Line::from(""),
            Line::from(Span::styled(
                format!(
                    "{}: {}",
                    loc(lang, "Fayl", "File", "Файл", "Dosya"),
                    truncate_display(fname, preview_inner.width.saturating_sub(8) as usize)
                ),
                Style::default().fg(palette.text_primary),
            )),
            Line::from(Span::styled(
                format!(
                    "{}: {}  ·  {}: {}",
                    loc(lang, "Ölçü", "Size", "Размер", "Boyut"),
                    size_s,
                    loc(lang, "Növ", "Type", "Тип", "Tür"),
                    state.media_type
                ),
                palette.style_muted(),
            )),
            Line::from(""),
            Line::from(Span::styled(
                loc(
                    lang,
                    "Video pleyerdə açmaq üçün [o] basın",
                    "Press [o] to play in native video player",
                    "Нажмите [o] для воспроизведения в плеере",
                    "Video oynatıcıda açmak için [o] basın",
                ),
                Style::default().fg(palette.success),
            )),
        ];
        f.render_widget(
            Paragraph::new(v_lines)
                .alignment(Alignment::Center)
                .wrap(Wrap { trim: true }),
            preview_inner,
        );
    } else if !state.preview_lines.is_empty() {
        f.render_widget(
            Paragraph::new(state.preview_lines.clone()).alignment(Alignment::Center),
            preview_inner,
        );
    } else {
        let err = state.preview_error.as_deref().unwrap_or(loc(
            lang,
            "Önizləmə əlçatan deyil (xaricdə açmaq üçün [o] basın)",
            "Preview unavailable (press [o] to open externally)",
            "Предпросмотр недоступен (нажмите [o] для открытия)",
            "Önizleme kullanılamıyor (harici açmak için [o] basın)",
        ));
        f.render_widget(
            Paragraph::new(format!("\n  {}", err))
                .alignment(Alignment::Center)
                .style(palette.style_muted())
                .wrap(Wrap { trim: true }),
            preview_inner,
        );
    }
}

fn render_meta_pane(
    f: &mut Frame,
    area: Rect,
    palette: &Palette,
    lang: Lang,
    state: &MediaViewerState,
) {
    let meta_block = Block::default()
        .borders(Borders::ALL)
        .border_style(palette.style_border(false))
        .title(loc(lang, " Təfərrüatlar ", " Details ", " Детали ", " Detaylar "));
    let meta_inner = meta_block.inner(area);
    f.render_widget(meta_block, area);

    let cur = state.current_slide();
    let size_bytes = cur.map(|s| s.file_size_bytes).unwrap_or(0);
    let mut meta_lines = vec![
        Line::from(vec![
            Span::styled(
                format!("{:<11}", loc(lang, "ID / Kod:", "ID / Code:", "ID / Код:", "ID / Kod:")),
                palette.style_muted(),
            ),
            Span::styled(
                state.shortcode.as_deref().unwrap_or(&state.item_id).to_string(),
                Style::default()
                    .fg(palette.text_primary)
                    .add_modifier(Modifier::BOLD),
            ),
        ]),
        Line::from(vec![
            Span::styled(
                format!("{:<11}", loc(lang, "Növ:", "Type:", "Тип:", "Tür:")),
                palette.style_muted(),
            ),
            Span::styled(
                cur.map(|s| s.media_type.clone())
                    .unwrap_or_else(|| state.media_type.clone()),
                Style::default().fg(palette.accent),
            ),
            Span::styled(
                format!(
                    "   {}: {}",
                    loc(lang, "Ölçü", "Size", "Размер", "Boyut"),
                    format_bytes(size_bytes)
                ),
                palette.style_muted(),
            ),
        ]),
        Line::from(vec![
            Span::styled(format!("{:<11}", format!("{}:", tr(lang, Key::Status))), palette.style_muted()),
            Span::styled(
                t_download_status(lang, &state.status).to_string(),
                Style::default().fg(if state.status == "completed" {
                    palette.success
                } else {
                    palette.warning
                }),
            ),
            if state.is_vanished {
                Span::styled(
                    format!("  [{}]", tr(lang, Key::LblVanished).to_uppercase()),
                    Style::default()
                        .fg(palette.danger)
                        .add_modifier(Modifier::BOLD),
                )
            } else {
                Span::raw("")
            },
        ]),
    ];

    if let Some((w, h)) = state.image_dims {
        meta_lines.push(Line::from(vec![
            Span::styled(
                format!("{:<11}", loc(lang, "Piksel:", "Pixels:", "Пиксели:", "Piksel:")),
                palette.style_muted(),
            ),
            Span::styled(format!("{} x {}", w, h), Style::default().fg(palette.text_primary)),
        ]));
    }
    if !state.posted_at.is_empty() {
        meta_lines.push(Line::from(vec![
            Span::styled(
                format!("{:<11}", loc(lang, "Tarix:", "Date:", "Дата:", "Tarih:")),
                palette.style_muted(),
            ),
            Span::styled(
                format!(
                    "{} ({})",
                    state.posted_at.chars().take(16).collect::<String>(),
                    format_relative_time(Some(&state.posted_at))
                ),
                Style::default().fg(palette.text_primary),
            ),
        ]));
    }
    if state.slides.len() > 1 {
        let slide_lbl = cur
            .map(|s| s.label.as_str())
            .filter(|l| !l.is_empty())
            .unwrap_or(loc(lang, "Slayd", "Slide", "Слайд", "Slayt"));
        meta_lines.push(Line::from(vec![
            Span::styled(
                format!("{:<11}", loc(lang, "Karusel:", "Carousel:", "Карусель:", "Karusel:")),
                palette.style_muted(),
            ),
            Span::styled(
                format!("{} ({}/{})  [←/→]", slide_lbl, state.slide_idx + 1, state.slides.len()),
                Style::default().fg(palette.accent),
            ),
        ]));
    }
    if let Some(slide) = cur {
        if !slide.relative_path.is_empty() {
            let short_file = slide
                .relative_path
                .rsplit('/')
                .next()
                .unwrap_or(&slide.relative_path);
            meta_lines.push(Line::from(vec![
                Span::styled(
                    format!("{:<11}", loc(lang, "Arxiv:", "Archive:", "Архив:", "Arşiv:")),
                    palette.style_muted(),
                ),
                Span::styled(
                    truncate_display(short_file, meta_inner.width.saturating_sub(12) as usize),
                    palette.style_muted(),
                ),
            ]));
        }
    }

    if !state.caption.trim().is_empty() {
        meta_lines.push(Line::from(""));
        meta_lines.push(Line::from(Span::styled(
            loc(lang, "Açıqlama:", "Caption:", "Описание:", "Açıklama:"),
            palette.style_accent(),
        )));
        meta_lines.push(Line::from(Span::styled(
            crate::output::table::sanitize_tui_text(state.caption.trim()),
            Style::default().fg(palette.text_primary),
        )));
    }

    f.render_widget(Paragraph::new(meta_lines).wrap(Wrap { trim: true }), meta_inner);
}
