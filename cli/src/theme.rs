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
    // Modern Termux / Windows Terminal / macOS default to UTF-8 even if LANG is unset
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

    /// Diagonal InstaLogger spectrum stops derived from web/public/instalogger-icon.svg:
    /// #4c68d7 -> #8a3ab9 -> #cd486b -> #e95950 -> #fbad50
    pub fn brand_gradient_color(&self, t: f32) -> Color {
        let clamped = t.clamp(0.0, 1.0);
        match self.tier {
            ColorTier::Plain => Color::Reset,
            ColorTier::Ansi16 => {
                if clamped < 0.33 {
                    Color::Blue
                } else if clamped < 0.66 {
                    Color::Magenta
                } else {
                    Color::Yellow
                }
            }
            ColorTier::Color256 => {
                let stops = [62u8, 97, 168, 203, 215];
                let idx = ((clamped * (stops.len() - 1) as f32).round() as usize)
                    .min(stops.len() - 1);
                Color::Indexed(stops[idx])
            }
            ColorTier::Truecolor => {
                let stops: [(f32, f32, f32); 5] = [
                    (76.0, 104.0, 215.0),  // #4c68d7
                    (138.0, 58.0, 185.0),  // #8a3ab9
                    (205.0, 72.0, 107.0),  // #cd486b
                    (233.0, 89.0, 80.0),   // #e95950
                    (251.0, 173.0, 80.0),  // #fbad50
                ];
                let scaled = clamped * (stops.len() - 1) as f32;
                let idx = (scaled.floor() as usize).min(stops.len() - 2);
                let frac = scaled - idx as f32;
                let a = stops[idx];
                let b = stops[idx + 1];
                Color::Rgb(
                    (a.0 + (b.0 - a.0) * frac).round() as u8,
                    (a.1 + (b.1 - a.1) * frac).round() as u8,
                    (a.2 + (b.2 - a.2) * frac).round() as u8,
                )
            }
        }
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
        if width >= 72 {
            Self::Full
        } else if width >= 48 {
            Self::Compact
        } else {
            Self::Mini
        }
    }
}

/// Renders the InstaLogger concentric radar emblem as ratatui `Line`s.
pub fn logo_tui_lines(palette: &Palette, size: LogoSize, meta: &[String]) -> Vec<Line<'static>> {
    match size {
        LogoSize::Full => {
            let art: [&str; 5] = if palette.unicode {
                [
                    "   ╭───╮   ",
                    "  ╭╯ ╭─┼─  ",
                    "  │  │ ◉ │ ",
                    "  ╰╮ ╰───╯ ",
                    "   ╰─────╯ ",
                ]
            } else {
                [
                    "   .---.   ",
                    "  / .-+-.  ",
                    " |  | (*) |",
                    "  \\ '---'  ",
                    "   '-----' ",
                ]
            };
            art.iter()
                .enumerate()
                .map(|(row, line)| {
                    let mut spans = colorize_radar_row(palette, line, row, art.len());
                    spans.push(Span::raw("  "));
                    if let Some(text) = meta.get(row) {
                        let style = if row == 0 {
                            Style::default()
                                .fg(palette.text_primary)
                                .add_modifier(Modifier::BOLD)
                        } else if row == 1 {
                            palette.style_muted()
                        } else {
                            Style::default().fg(palette.text_primary)
                        };
                        spans.push(Span::styled(text.clone(), style));
                    }
                    Line::from(spans)
                })
                .collect()
        }
        LogoSize::Compact => {
            let art: [&str; 2] = if palette.unicode {
                ["╭─◉─╮", "╰───╯"]
            } else {
                ["(*)", "---"]
            };
            art.iter()
                .enumerate()
                .map(|(row, line)| {
                    let mut spans = colorize_radar_row(palette, line, row, 2);
                    spans.push(Span::raw(" "));
                    if let Some(text) = meta.get(row) {
                        let style = if row == 0 {
                            Style::default()
                                .fg(palette.text_primary)
                                .add_modifier(Modifier::BOLD)
                        } else {
                            palette.style_muted()
                        };
                        spans.push(Span::styled(text.clone(), style));
                    }
                    Line::from(spans)
                })
                .collect()
        }
        LogoSize::Mini => {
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
            vec![Line::from(spans)]
        }
    }
}

fn colorize_radar_row(
    palette: &Palette,
    row_str: &str,
    row_idx: usize,
    total_rows: usize,
) -> Vec<Span<'static>> {
    let chars: Vec<char> = row_str.chars().collect();
    let len = chars.len().max(1);
    chars
        .into_iter()
        .enumerate()
        .map(|(col_idx, ch)| {
            if ch == ' ' {
                return Span::raw(" ");
            }
            if ch == '◉' || ch == '*' {
                let st = if palette.tier == ColorTier::Plain {
                    Style::default().add_modifier(Modifier::BOLD)
                } else {
                    Style::default()
                        .fg(Color::White)
                        .add_modifier(Modifier::BOLD)
                };
                return Span::styled(ch.to_string(), st);
            }
            // Diagonal gradient top-right (0.0) -> bottom-left (1.0) matching SVG
            let x_inv = 1.0 - (col_idx as f32 / (len.saturating_sub(1).max(1)) as f32);
            let y_norm = row_idx as f32 / (total_rows.saturating_sub(1).max(1)) as f32;
            let t = (x_inv * 0.45 + y_norm * 0.55).clamp(0.0, 1.0);
            Span::styled(
                ch.to_string(),
                Style::default()
                    .fg(palette.brand_gradient_color(t))
                    .add_modifier(Modifier::BOLD),
            )
        })
        .collect()
}

/// Renders the InstaLogger radar banner directly to an ANSI-styled string for CLI commands.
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
        match fg {
            Color::Rgb(r, g, b) => codes.push(format!("38;2;{};{};{}", r, g, b)),
            Color::Indexed(n) => codes.push(format!("38;5;{}", n)),
            Color::Black => codes.push("30".into()),
            Color::Red => codes.push("31".into()),
            Color::Green => codes.push("32".into()),
            Color::Yellow => codes.push("33".into()),
            Color::Blue => codes.push("34".into()),
            Color::Magenta => codes.push("35".into()),
            Color::Cyan => codes.push("36".into()),
            Color::Gray => codes.push("37".into()),
            Color::DarkGray => codes.push("90".into()),
            Color::White => codes.push("97".into()),
            _ => {}
        }
    }
    if codes.is_empty() {
        text.to_string()
    } else {
        format!("\x1b[{}m{}\x1b[0m", codes.join(";"), text)
    }
}
