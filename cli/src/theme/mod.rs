mod logo;

use ratatui::style::{Color, Modifier, Style};
use std::io::IsTerminal;

use crate::config::ThemePolarity;

pub use logo::{logo_tui_lines, render_cli_banner, LogoSize};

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
