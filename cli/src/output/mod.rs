pub mod progress;
pub mod prompt;
pub mod table;

use chrono::{DateTime, Utc};
use serde::Serialize;

use crate::theme::{ansi_wrap, Palette, TerminalCaps};
use ratatui::style::{Modifier, Style};

#[derive(Debug, Clone, Copy)]
pub struct OutputCtx {
    pub json: bool,
    pub quiet: bool,
    pub non_interactive: bool,
    pub caps: TerminalCaps,
    pub width: u16,
}

impl OutputCtx {
    pub fn new(json: bool, quiet: bool, non_interactive: bool, caps: TerminalCaps) -> Self {
        let width = crossterm::terminal::size().map(|(w, _)| w).unwrap_or(80);
        Self {
            json,
            quiet,
            non_interactive,
            caps,
            width,
        }
    }

    pub fn palette(&self) -> Palette {
        self.caps.palette()
    }

    pub fn print_json<T: Serialize>(&self, val: &T) {
        if let Ok(s) = serde_json::to_string_pretty(val) {
            println!("{}", s);
        }
    }

    pub fn ok(&self, msg: &str) {
        if self.quiet || self.json {
            return;
        }
        let p = self.palette();
        let mark = if p.unicode { "✓" } else { "[OK]" };
        if self.caps.ansi_enabled() {
            println!(
                "{} {}",
                ansi_wrap(mark, Style::default().fg(p.success).add_modifier(Modifier::BOLD)),
                msg
            );
        } else {
            println!("{} {}", mark, msg);
        }
    }

    pub fn warn(&self, msg: &str) {
        if self.json {
            eprintln!("WARN: {}", msg);
            return;
        }
        let p = self.palette();
        let mark = if p.unicode { "!" } else { "[WARN]" };
        if self.caps.ansi_enabled() {
            eprintln!(
                "{} {}",
                ansi_wrap(mark, Style::default().fg(p.warning).add_modifier(Modifier::BOLD)),
                msg
            );
        } else {
            eprintln!("{} {}", mark, msg);
        }
    }

    pub fn err(&self, msg: &str) {
        let p = self.palette();
        let mark = if p.unicode { "✕" } else { "[ERR]" };
        if self.caps.ansi_enabled() && !self.json {
            eprintln!(
                "{} {}",
                ansi_wrap(mark, Style::default().fg(p.danger).add_modifier(Modifier::BOLD)),
                msg
            );
        } else {
            eprintln!("{} {}", mark, msg);
        }
    }

    pub fn section(&self, title: &str) {
        if self.quiet || self.json {
            return;
        }
        let p = self.palette();
        let line_char = if p.unicode { "─" } else { "-" };
        let rule_len = (self.width as usize).saturating_sub(title.chars().count() + 4).clamp(4, 48);
        if self.caps.ansi_enabled() {
            println!(
                "\n{} {}",
                ansi_wrap(title, Style::default().fg(p.accent).add_modifier(Modifier::BOLD)),
                ansi_wrap(&line_char.repeat(rule_len), p.style_muted())
            );
        } else {
            println!("\n{} {}", title, line_char.repeat(rule_len));
        }
    }

    pub fn kv(&self, label: &str, value: &str) {
        if self.quiet || self.json {
            return;
        }
        let p = self.palette();
        let label_col = format!("{:<20}", label);
        if self.caps.ansi_enabled() {
            println!("  {} {}", ansi_wrap(&label_col, p.style_muted()), value);
        } else {
            println!("  {} {}", label_col, value);
        }
    }
}

pub fn format_bytes(bytes: u64) -> String {
    const KB: f64 = 1024.0;
    const MB: f64 = KB * 1024.0;
    const GB: f64 = MB * 1024.0;
    let b = bytes as f64;
    if b >= GB {
        format!("{:.2} GB", b / GB)
    } else if b >= MB {
        format!("{:.1} MB", b / MB)
    } else if b >= KB {
        format!("{:.1} KB", b / KB)
    } else {
        format!("{} B", bytes)
    }
}

pub fn format_speed(bps: i64) -> String {
    if bps <= 0 {
        return "-".to_string();
    }
    format!("{}/s", format_bytes(bps as u64))
}

pub fn format_count(n: i64) -> String {
    if n >= 1_000_000 {
        format!("{:.1}M", n as f64 / 1_000_000.0)
    } else if n >= 10_000 {
        format!("{:.1}K", n as f64 / 1_000.0)
    } else {
        n.to_string()
    }
}

pub fn format_relative_time(iso: Option<&str>) -> String {
    let Some(raw) = iso else {
        return "-".to_string();
    };
    let Ok(dt) = DateTime::parse_from_rfc3339(raw) else {
        return raw.chars().take(16).collect();
    };
    let secs = (Utc::now() - dt.with_timezone(&Utc)).num_seconds();
    if secs < 0 {
        return "now".to_string();
    }
    if secs < 60 {
        format!("{}s", secs)
    } else if secs < 3600 {
        format!("{}m", secs / 60)
    } else if secs < 86400 {
        format!("{}h", secs / 3600)
    } else {
        format!("{}d", secs / 86400)
    }
}

pub fn render_bar(ratio: f64, width: usize, unicode: bool) -> String {
    let w = width.max(4);
    let clamped = ratio.clamp(0.0, 1.0);
    let filled = (clamped * w as f64).round() as usize;
    let empty = w.saturating_sub(filled);
    if unicode {
        format!("{}{}", "█".repeat(filled), "░".repeat(empty))
    } else {
        format!("{}{}", "#".repeat(filled), "-".repeat(empty))
    }
}

pub fn render_sparkline(values: &[i64], max_points: usize, unicode: bool) -> String {
    if values.is_empty() {
        return "-".to_string();
    }
    let sampled: Vec<i64> = if values.len() > max_points && max_points > 0 {
        let step = values.len() as f64 / max_points as f64;
        (0..max_points)
            .map(|i| values[((i as f64 * step) as usize).min(values.len() - 1)])
            .collect()
    } else {
        values.to_vec()
    };
    let min = *sampled.iter().min().unwrap_or(&0);
    let max = *sampled.iter().max().unwrap_or(&0);
    let span = (max - min).max(1) as f64;
    let glyphs: &[char] = if unicode {
        &['▁', '▂', '▃', '▄', '▅', '▆', '▇', '█']
    } else {
        &['.', '_', '-', '=', '+', '*', '#', '@']
    };
    sampled
        .into_iter()
        .map(|v| {
            let norm = (v - min) as f64 / span;
            let idx = ((norm * (glyphs.len() - 1) as f64).round() as usize).min(glyphs.len() - 1);
            glyphs[idx]
        })
        .collect()
}

pub fn human_provider_name(raw: &str) -> &str {
    let trimmed = raw.trim();
    if trimmed.eq_ignore_ascii_case("yt-dlp") {
        "Video Engine"
    } else if trimmed.eq_ignore_ascii_case("gallery-dl") {
        "Gallery Engine"
    } else if trimmed.eq_ignore_ascii_case("instaloader-http") {
        "Direct Web"
    } else if trimmed.eq_ignore_ascii_case("cached") {
        "Local Cache"
    } else {
        trimmed
    }
}
