use ratatui::style::{Color, Modifier, Style};
use ratatui::text::{Line, Span};
use std::io::IsTerminal;

use crate::config::ThemePolarity;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ColorTier {
    Plain,
    Ansi16,
    Color256,
    Truecolor,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ColorPref {
    Auto,
    Always,
    Never,
}

#[derive(Debug, Clone, Copy)]
pub struct TerminalCaps {
    pub color: ColorTier,
    pub unicode: bool,
    pub is_tty: bool,
    pub polarity: ThemePolarity,
}

impl TerminalCaps {
    pub fn detect(color_pref: ColorPref, ascii_forced: bool, polarity: ThemePolarity) -> Self {
        let is_tty = std::io::stdout().is_terminal();
        let color = detect_color_tier(color_pref, is_tty);
        let unicode = !ascii_forced && detect_unicode_support();
        Self {
            color,
            unicode,
            is_tty,
            polarity,
        }
    }

    pub fn palette(&self) -> Palette {
        Palette::from_caps(*self)
    }

    pub fn ansi_enabled(&self) -> bool {
        self.color != ColorTier::Plain
    }
}

pub fn detect_color_tier(pref: ColorPref, is_tty: bool) -> ColorTier {
    if pref == ColorPref::Never {
        return ColorTier::Plain;
    }
    let no_color = std::env::var_os("NO_COLOR").is_some_and(|v| !v.is_empty());
    let term = std::env::var("TERM").unwrap_or_default().to_ascii_lowercase();
    if pref == ColorPref::Auto && (no_color || !is_tty || term == "dumb") {
        return ColorTier::Plain;
    }
    let colorterm = std::env::var("COLORTERM")
        .unwrap_or_default()
        .to_ascii_lowercase();
    let term_prog = std::env::var("TERM_PROGRAM")
        .unwrap_or_default()
        .to_ascii_lowercase();
    let is_termux = std::env::var_os("TERMUX_VERSION").is_some();

    if colorterm.contains("truecolor")
        || colorterm.contains("24bit")
        || is_termux
        || matches!(
            term_prog.as_str(),
            "wezterm" | "iterm.app" | "vscode" | "ghostty" | "alacritty" | "kitty"
        )
    {
        return ColorTier::Truecolor;
    }
    if term.contains("256color") {
        return ColorTier::Color256;
    }
    ColorTier::Ansi16
}

fn detect_unicode_support() -> bool {
    let term = std::env::var("TERM").unwrap_or_default().to_ascii_lowercase();
    if term == "dumb" {
        return false;
    }
    for key in ["LC_ALL", "LC_CTYPE", "LANG"] {
        if let Ok(val) = std::env::var(key) {
            let up = val.to_ascii_uppercase();
            if up.contains("UTF-8") || up.contains("UTF8") {
                return true;
            }
        }
    }
    std::env::var_os("TERMUX_VERSION").is_some()
        || std::env::var_os("WT_SESSION").is_some()
        || cfg!(target_os = "macos")
        || cfg!(target_os = "linux")
}

#[derive(Debug, Clone, Copy)]
pub struct Palette {
    pub tier: ColorTier,
    pub unicode: bool,
    pub bg_canvas: Color,
    pub bg_surface: Color,
    pub bg_selected: Color,
    pub border: Color,
    pub border_focus: Color,
    pub text_primary: Color,
    pub text_muted: Color,
    pub accent: Color,
    pub success: Color,
    pub warning: Color,
    pub danger: Color,
}

impl Palette {
    pub fn from_caps(caps: TerminalCaps) -> Self {
        let light = caps.polarity == ThemePolarity::Light;
        match caps.color {
            ColorTier::Truecolor => Self {
                tier: caps.color,
                unicode: caps.unicode,
                bg_canvas: if caps.polarity == ThemePolarity::Dark {
                    Color::Rgb(16, 18, 22)
                } else if light {
                    Color::Rgb(248, 249, 251)
                } else {
                    Color::Reset
                },
                bg_surface: if light {
                    Color::Rgb(238, 240, 244)
                } else {
                    Color::Rgb(24, 26, 31)
                },
                bg_selected: if light {
                    Color::Rgb(220, 226, 242)
                } else {
                    Color::Rgb(37, 42, 54)
                },
                border: if light {
                    Color::Rgb(203, 210, 222)
                } else {
                    Color::Rgb(50, 55, 68)
                },
                border_focus: Color::Rgb(110, 132, 247),
                text_primary: if light {
                    Color::Rgb(23, 25, 31)
                } else if caps.polarity == ThemePolarity::Dark {
                    Color::Rgb(243, 244, 246)
                } else {
                    Color::Reset
                },
                text_muted: if light {
                    Color::Rgb(100, 108, 125)
                } else {
                    Color::Rgb(139, 146, 165)
                },
                accent: Color::Rgb(110, 132, 247),
                success: Color::Rgb(52, 211, 153),
                warning: Color::Rgb(251, 191, 36),
                danger: Color::Rgb(248, 113, 113),
            },
            ColorTier::Color256 => Self {
                tier: caps.color,
                unicode: caps.unicode,
                bg_canvas: Color::Reset,
                bg_surface: if light { Color::Indexed(254) } else { Color::Indexed(234) },
                bg_selected: if light { Color::Indexed(189) } else { Color::Indexed(236) },
                border: Color::Indexed(238),
                border_focus: Color::Indexed(69),
                text_primary: Color::Reset,
                text_muted: Color::Indexed(245),
                accent: Color::Indexed(69),
                success: Color::Indexed(78),
                warning: Color::Indexed(214),
                danger: Color::Indexed(203),
            },
            ColorTier::Ansi16 => Self {
                tier: caps.color,
                unicode: caps.unicode,
                bg_canvas: Color::Reset,
                bg_surface: Color::Reset,
                bg_selected: Color::DarkGray,
                border: Color::DarkGray,
                border_focus: Color::Blue,
                text_primary: Color::Reset,
                text_muted: Color::Gray,
                accent: Color::Blue,
                success: Color::Green,
                warning: Color::Yellow,
                danger: Color::Red,
            },
            ColorTier::Plain => Self {
                tier: caps.color,
                unicode: caps.unicode,
                bg_canvas: Color::Reset,
                bg_surface: Color::Reset,
                bg_selected: Color::Reset,
                border: Color::Reset,
                border_focus: Color::Reset,
                text_primary: Color::Reset,
                text_muted: Color::Reset,
                accent: Color::Reset,
                success: Color::Reset,
                warning: Color::Reset,
                danger: Color::Reset,
            },
        }
    }

    pub fn style_selected(&self) -> Style {
        if self.tier == ColorTier::Plain {
            Style::default().add_modifier(Modifier::REVERSED | Modifier::BOLD)
        } else {
            Style::default()
                .bg(self.bg_selected)
                .fg(self.text_primary)
                .add_modifier(Modifier::BOLD)
        }
    }

    pub fn style_muted(&self) -> Style {
        if self.tier == ColorTier::Plain {
            Style::default().add_modifier(Modifier::DIM)
        } else {
            Style::default().fg(self.text_muted)
        }
    }

    pub fn style_accent(&self) -> Style {
        if self.tier == ColorTier::Plain {
            Style::default().add_modifier(Modifier::BOLD)
        } else {
            Style::default().fg(self.accent).add_modifier(Modifier::BOLD)
        }
    }

    pub fn style_border(&self, focused: bool) -> Style {
        if focused {
            if self.tier == ColorTier::Plain {
                Style::default().add_modifier(Modifier::BOLD)
            } else {
                Style::default().fg(self.border_focus)
            }
        } else {
            Style::default().fg(self.border)
        }
    }

    pub fn quantize_rgb(&self, rgb: (u8, u8, u8)) -> Color {
        let (r, g, b) = rgb;
        match self.tier {
            ColorTier::Truecolor => Color::Rgb(r, g, b),
            ColorTier::Color256 => {
                if r > 240 && g > 240 && b > 240 {
                    Color::Indexed(231)
                } else {
                    let ri = ((r as u16 * 5 + 127) / 255) as u8;
                    let gi = ((g as u16 * 5 + 127) / 255) as u8;
                    let bi = ((b as u16 * 5 + 127) / 255) as u8;
                    Color::Indexed(16 + 36 * ri + 6 * gi + bi)
                }
            }
            ColorTier::Ansi16 => {
                if r > 210 && g > 210 && b > 210 {
                    Color::White
                } else if b > r && b > g {
                    Color::Blue
                } else if r > 180 && g > 140 {
                    Color::Yellow
                } else if r > 170 && b > 100 {
                    Color::Magenta
                } else {
                    Color::Red
                }
            }
            ColorTier::Plain => Color::Reset,
        }
    }

    pub fn brand_gradient_color(&self, t: f32) -> Color {
        let clamped = t.clamp(0.0, 1.0);
        let stops: [(f32, f32, f32); 5] = [
            (76.0, 104.0, 215.0),
            (138.0, 58.0, 185.0),
            (205.0, 72.0, 107.0),
            (233.0, 89.0, 80.0),
            (251.0, 173.0, 80.0),
        ];
        let scaled = clamped * (stops.len() - 1) as f32;
        let idx = (scaled.floor() as usize).min(stops.len() - 2);
        let frac = scaled - idx as f32;
        let a = stops[idx];
        let b = stops[idx + 1];
        self.quantize_rgb((
            (a.0 + (b.0 - a.0) * frac).round() as u8,
            (a.1 + (b.1 - a.1) * frac).round() as u8,
            (a.2 + (b.2 - a.2) * frac).round() as u8,
        ))
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LogoSize {
    Full,
    Compact,
    Mini,
}

impl LogoSize {
    pub fn for_width(width: u16) -> Self {
        if width >= 66 {
            Self::Full
        } else if width >= 46 {
            Self::Compact
        } else {
            Self::Mini
        }
    }
}

fn lerp_f32(a: f32, b: f32, t: f32) -> f32 {
    a + (b - a) * t
}

/// Samples the authentic InstaLogger squircle background gradient matching `ic_launcher.png` / `instalogger-icon.svg`.
fn sample_icon_bg(nx: f32, ny: f32) -> (f32, f32, f32) {
    let t_lin = (nx * 0.42 + ny * 0.58).clamp(0.0, 1.0);
    let lin_stops: [(f32, (f32, f32, f32)); 5] = [
        (0.00, (58.0, 92.0, 214.0)),
        (0.28, (132.0, 54.0, 186.0)),
        (0.56, (206.0, 46.0, 118.0)),
        (0.82, (238.0, 68.0, 72.0)),
        (1.00, (249.0, 148.0, 46.0)),
    ];
    let mut r = 249.0;
    let mut g = 148.0;
    let mut b = 46.0;
    for i in 0..lin_stops.len() - 1 {
        let (t0, c0) = lin_stops[i];
        let (t1, c1) = lin_stops[i + 1];
        if t_lin >= t0 && t_lin <= t1 {
            let f = (t_lin - t0) / (t1 - t0).max(1e-6);
            r = lerp_f32(c0.0, c1.0, f);
            g = lerp_f32(c0.1, c1.1, f);
            b = lerp_f32(c0.2, c1.2, f);
            break;
        }
    }

    // Bottom-left warm golden radial glow
    let t_rad = ((nx - 0.26).hypot(ny - 0.96) / 0.72).min(1.0);
    let rad_stops: [(f32, (f32, f32, f32, f32)); 4] = [
        (0.00, (254.0, 214.0, 92.0, 0.96)),
        (0.30, (248.0, 152.0, 24.0, 0.78)),
        (0.62, (238.0, 86.0, 36.0, 0.35)),
        (1.00, (230.0, 48.0, 60.0, 0.0)),
    ];
    let mut rr = 0.0;
    let mut rg = 0.0;
    let mut rb = 0.0;
    let mut ra = 0.0;
    for i in 0..rad_stops.len() - 1 {
        let (t0, c0) = rad_stops[i];
        let (t1, c1) = rad_stops[i + 1];
        if t_rad >= t0 && t_rad <= t1 {
            let f = (t_rad - t0) / (t1 - t0).max(1e-6);
            rr = lerp_f32(c0.0, c1.0, f);
            rg = lerp_f32(c0.1, c1.1, f);
            rb = lerp_f32(c0.2, c1.2, f);
            ra = lerp_f32(c0.3, c1.3, f);
            break;
        }
    }

    (
        (r * (1.0 - ra) + rr * ra).clamp(0.0, 255.0),
        (g * (1.0 - ra) + rg * ra).clamp(0.0, 255.0),
        (b * (1.0 - ra) + rb * ra).clamp(0.0, 255.0),
    )
}

fn inside_squircle(nx: f32, ny: f32) -> bool {
    let radius = 0.23_f32;
    let cx = nx.clamp(radius, 1.0 - radius);
    let cy = ny.clamp(radius, 1.0 - radius);
    (nx - cx).hypot(ny - cy) <= radius
}

/// Evaluates the authentic white InstaLogger concentric radar symbol with 12-o'clock stem and open top-right wedge.
fn inside_radar_glyph(nx: f32, ny: f32, thick: f32) -> bool {
    let cx = 0.50_f32;
    let cy = 0.52_f32;
    let dx = nx - cx;
    let dy = ny - cy;
    let dist = dx.hypot(dy);
    let angle = (dx.atan2(-dy).to_degrees() + 360.0) % 360.0;

    let r_outer = 0.34_f32;
    let r_inner = 0.20_f32;
    let r_dot = 0.068_f32;

    if dist <= r_dot {
        return true;
    }
    if dx.abs() <= thick * 0.52 && ny >= (cy - r_outer - thick * 0.40) && ny <= cy {
        return true;
    }
    if (dist - r_outer).abs() <= thick * 0.52 {
        if angle >= 44.0 || angle <= 2.0 {
            return true;
        }
        let rad = 44.0_f32.to_radians();
        let ex = cx + r_outer * rad.sin();
        let ey = cy - r_outer * rad.cos();
        if (nx - ex).hypot(ny - ey) <= thick * 0.52 {
            return true;
        }
    }
    if (dist - r_inner).abs() <= thick * 0.52 {
        if angle >= 46.0 || angle <= 2.0 {
            return true;
        }
        let rad = 46.0_f32.to_radians();
        let ex = cx + r_inner * rad.sin();
        let ey = cy - r_inner * rad.cos();
        if (nx - ex).hypot(ny - ey) <= thick * 0.52 {
            return true;
        }
    }
    false
}

fn rasterize_icon_pixels(width: usize, height: usize) -> Vec<Vec<Option<(u8, u8, u8)>>> {
    let ss = 5usize;
    let thick = if width <= 15 { 0.066 } else { 0.056 };
    let mut grid = Vec::with_capacity(height);
    for y in 0..height {
        let mut row = Vec::with_capacity(width);
        for x in 0..width {
            let mut bg_hits = 0usize;
            let mut white_hits = 0usize;
            let mut r_acc = 0.0_f32;
            let mut g_acc = 0.0_f32;
            let mut b_acc = 0.0_f32;
            for sy in 0..ss {
                for sx in 0..ss {
                    let nx = (x as f32 + (sx as f32 + 0.5) / ss as f32) / width as f32;
                    let ny = (y as f32 + (sy as f32 + 0.5) / ss as f32) / height as f32;
                    if inside_squircle(nx, ny) {
                        bg_hits += 1;
                        if inside_radar_glyph(nx, ny, thick) {
                            white_hits += 1;
                        } else {
                            let (cr, cg, cb) = sample_icon_bg(nx, ny);
                            r_acc += cr;
                            g_acc += cg;
                            b_acc += cb;
                        }
                    }
                }
            }
            if (bg_hits as f32) < (ss * ss) as f32 * 0.45 {
                row.push(None);
            } else if white_hits == bg_hits {
                row.push(Some((255, 255, 255)));
            } else {
                let wf = white_hits as f32 / bg_hits as f32;
                let blend = if wf >= 0.40 {
                    (0.78 + wf * 0.35).min(1.0)
                } else {
                    wf * 0.75
                };
                let non_w = (bg_hits - white_hits).max(1) as f32;
                let br = r_acc / non_w;
                let bg = g_acc / non_w;
                let bb = b_acc / non_w;
                row.push(Some((
                    lerp_f32(br, 255.0, blend).round().clamp(0.0, 255.0) as u8,
                    lerp_f32(bg, 255.0, blend).round().clamp(0.0, 255.0) as u8,
                    lerp_f32(bb, 255.0, blend).round().clamp(0.0, 255.0) as u8,
                )));
            }
        }
        grid.push(row);
    }
    grid
}

/// Renders the InstaLogger app icon using crisp Unicode Half-Block (`▀`/`▄`) pixel graphics,
/// with automatic pure-ASCII fallback for dumb / `--ascii` / `NO_COLOR` terminals.
pub fn logo_tui_lines(palette: &Palette, size: LogoSize, meta: &[String]) -> Vec<Line<'static>> {
    if size == LogoSize::Mini {
        let mark = if palette.unicode { "◉" } else { "(*)" };
        let mut spans = vec![
            Span::styled(
                mark.to_string(),
                Style::default()
                    .fg(palette.brand_gradient_color(0.45))
                    .add_modifier(Modifier::BOLD),
            ),
            Span::raw(" "),
            Span::styled(
                "InstaLogger".to_string(),
                Style::default()
                    .fg(palette.text_primary)
                    .add_modifier(Modifier::BOLD),
            ),
        ];
        if let Some(first) = meta.first() {
            spans.push(Span::raw("  "));
            spans.push(Span::styled(first.clone(), palette.style_muted()));
        }
        return vec![Line::from(spans)];
    }

    // Pure ASCII / Plain fallback (clean bold geometric radar, no crooked thin wireframes)
    if !palette.unicode || palette.tier == ColorTier::Plain {
        let ascii_art: [&str; 7] = [
            "  .=========.  ",
            " /   .===.   \\ ",
            "|   /  |  \\   |",
            "|  |  (@)  |  |",
            "|   \\     /   |",
            " \\   '==='   / ",
            "  '========='  ",
        ];
        let start_row = (ascii_art.len().saturating_sub(meta.len())) / 2;
        return ascii_art
            .iter()
            .enumerate()
            .map(|(row, art_row)| {
                let mut spans = vec![Span::styled(
                    (*art_row).to_string(),
                    Style::default().add_modifier(Modifier::BOLD),
                )];
                if row >= start_row {
                    if let Some(text) = meta.get(row - start_row) {
                        spans.push(Span::raw("  "));
                        let st = if row == start_row {
                            Style::default().add_modifier(Modifier::BOLD)
                        } else {
                            palette.style_muted()
                        };
                        spans.push(Span::styled(text.clone(), st));
                    }
                }
                Line::from(spans)
            })
            .collect();
    }

    // Half-Block Pixel Art: exact InstaLogger app icon!
    // Odd width guarantees dead-center 1px vertical radar stem.
    let (px_w, px_h) = match size {
        LogoSize::Full => (19usize, 18usize),    // 19 cols x 9 rows
        LogoSize::Compact => (15usize, 14usize), // 15 cols x 7 rows
        LogoSize::Mini => (15usize, 14usize),
    };
    let pixels = rasterize_icon_pixels(px_w, px_h);
    let cell_rows = px_h / 2;
    let meta_start = cell_rows.saturating_sub(meta.len()) / 2;

    let mut lines = Vec::with_capacity(cell_rows);
    for r in 0..cell_rows {
        let top_row = &pixels[r * 2];
        let bot_row = &pixels[r * 2 + 1];
        let mut spans = Vec::with_capacity(px_w + 2);
        for x in 0..px_w {
            match (top_row[x], bot_row[x]) {
                (Some(t), Some(b)) => {
                    spans.push(Span::styled(
                        "▀",
                        Style::default()
                            .fg(palette.quantize_rgb(t))
                            .bg(palette.quantize_rgb(b)),
                    ));
                }
                (Some(t), None) => {
                    spans.push(Span::styled(
                        "▀",
                        Style::default().fg(palette.quantize_rgb(t)),
                    ));
                }
                (None, Some(b)) => {
                    spans.push(Span::styled(
                        "▄",
                        Style::default().fg(palette.quantize_rgb(b)),
                    ));
                }
                (None, None) => {
                    spans.push(Span::raw(" "));
                }
            }
        }
        if r >= meta_start {
            if let Some(text) = meta.get(r - meta_start) {
                spans.push(Span::raw("   "));
                let st = if r == meta_start {
                    Style::default()
                        .fg(palette.text_primary)
                        .add_modifier(Modifier::BOLD)
                } else if r == meta_start + 1 {
                    palette.style_muted()
                } else {
                    Style::default().fg(palette.text_primary)
                };
                spans.push(Span::styled(text.clone(), st));
            }
        }
        lines.push(Line::from(spans));
    }
    lines
}

/// Renders the InstaLogger app icon banner directly to an ANSI-styled string for CLI commands.
pub fn render_cli_banner(caps: &TerminalCaps, width: u16, meta: &[String]) -> String {
    let palette = caps.palette();
    let size = LogoSize::for_width(width);
    let lines = logo_tui_lines(&palette, size, meta);
    let mut out = String::new();
    for line in lines {
        for span in line.spans {
            if !caps.ansi_enabled() {
                out.push_str(&span.content);
            } else {
                out.push_str(&ansi_wrap(&span.content, span.style));
            }
        }
        out.push('\n');
    }
    out
}

pub fn ansi_wrap(text: &str, style: Style) -> String {
    let mut codes: Vec<String> = Vec::new();
    if style.add_modifier.contains(Modifier::BOLD) {
        codes.push("1".to_string());
    }
    if style.add_modifier.contains(Modifier::DIM) {
        codes.push("2".to_string());
    }
    if style.add_modifier.contains(Modifier::REVERSED) {
        codes.push("7".to_string());
    }
    if let Some(fg) = style.fg {
        push_color_code(&mut codes, fg, false);
    }
    if let Some(bg) = style.bg {
        push_color_code(&mut codes, bg, true);
    }
    if codes.is_empty() {
        text.to_string()
    } else {
        format!("\x1b[{}m{}\x1b[0m", codes.join(";"), text)
    }
}

fn push_color_code(codes: &mut Vec<String>, color: Color, is_bg: bool) {
    let base = if is_bg { 40 } else { 30 };
    match color {
        Color::Rgb(r, g, b) => {
            codes.push(format!("{};2;{};{};{}", if is_bg { 48 } else { 38 }, r, g, b));
        }
        Color::Indexed(n) => {
            codes.push(format!("{};5;{}", if is_bg { 48 } else { 38 }, n));
        }
        Color::Black => codes.push(base.to_string()),
        Color::Red => codes.push((base + 1).to_string()),
        Color::Green => codes.push((base + 2).to_string()),
        Color::Yellow => codes.push((base + 3).to_string()),
        Color::Blue => codes.push((base + 4).to_string()),
        Color::Magenta => codes.push((base + 5).to_string()),
        Color::Cyan => codes.push((base + 6).to_string()),
        Color::Gray => codes.push((base + 7).to_string()),
        Color::DarkGray => codes.push((if is_bg { 100 } else { 90 }).to_string()),
        Color::White => codes.push((if is_bg { 107 } else { 97 }).to_string()),
        _ => {}
    }
}
