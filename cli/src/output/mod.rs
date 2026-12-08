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

    pub fn info(&self, msg: &str) {
        if self.quiet || self.json {
            return;
        }
        let p = self.palette();
        let mark = if p.unicode { "i" } else { "[INFO]" };
        if self.caps.ansi_enabled() {
            println!(
                "{} {}",
                ansi_wrap(mark, Style::default().fg(p.accent).add_modifier(Modifier::BOLD)),
                msg
            );
        } else {
            println!("{} {}", mark, msg);
        }
    }

    pub fn header(&self, title: &str) {
        self.section(title);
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

/// Renders a multi-line high-resolution Braille (2x4 sub-pixel) or ASCII line chart for CLI history.
pub fn render_braille_chart(
    followers: &[i64],
    following: &[i64],
    timestamps: &[String],
    width: usize,
    height: usize,
    unicode: bool,
) -> String {
    if followers.is_empty() {
        return "  (no data)\n".to_string();
    }
    let cols = width.clamp(20, 72);
    let rows = height.clamp(5, 14);

    let mut min_v = i64::MAX;
    let mut max_v = i64::MIN;
    for &v in followers.iter().chain(following.iter()) {
        if v < min_v {
            min_v = v;
        }
        if v > max_v {
            max_v = v;
        }
    }
    if min_v == i64::MAX {
        return "  (no data)\n".to_string();
    }
    let pad = ((max_v - min_v) as f64 * 0.1).ceil().max(1.0) as i64;
    let lo = (min_v - pad).max(0);
    let hi = (max_v + pad).max(lo + 1);
    let mid = (lo + hi) / 2;
    let span = (hi - lo).max(1) as f64;

    let mut out = String::new();
    let lbl_hi = format_count(hi);
    let lbl_mid = format_count(mid);
    let lbl_lo = format_count(lo);
    let lbl_w = lbl_hi.len().max(lbl_mid.len()).max(lbl_lo.len()).max(5);

    if unicode {
        let px_w = cols * 2;
        let px_h = rows * 4;
        let mut grid = vec![0u8; cols * rows];

        let mut plot_series = |series: &[i64]| {
            if series.is_empty() {
                return;
            }
            let n = series.len();
            let mut prev: Option<(usize, usize)> = None;
            for (i, &val) in series.iter().enumerate() {
                let x = if n == 1 {
                    px_w / 2
                } else {
                    ((i as f64 / (n - 1) as f64) * (px_w - 1) as f64).round() as usize
                }
                .min(px_w - 1);
                let norm = ((val - lo) as f64 / span).clamp(0.0, 1.0);
                let y = ((1.0 - norm) * (px_h - 1) as f64).round() as usize;
                let y = y.min(px_h - 1);

                if let Some((x0, y0)) = prev {
                    let steps = x.abs_diff(x0).max(y.abs_diff(y0)).max(1);
                    for s in 0..=steps {
                        let t = s as f64 / steps as f64;
                        let ix = (x0 as f64 + (x as f64 - x0 as f64) * t).round() as usize;
                        let iy = (y0 as f64 + (y as f64 - y0 as f64) * t).round() as usize;
                        set_braille_dot(&mut grid, cols, ix.min(px_w - 1), iy.min(px_h - 1));
                    }
                } else {
                    set_braille_dot(&mut grid, cols, x, y);
                }
                prev = Some((x, y));
            }
        };

        plot_series(followers);
        if !following.is_empty() && following.iter().any(|&v| v > 0) {
            plot_series(following);
        }

        for r in 0..rows {
            let y_lbl = if r == 0 {
                lbl_hi.as_str()
            } else if r == rows / 2 {
                lbl_mid.as_str()
            } else if r + 1 == rows {
                lbl_lo.as_str()
            } else {
                ""
            };
            out.push_str(&format!("  {:>width$} │", y_lbl, width = lbl_w));
            for c in 0..cols {
                let bits = grid[r * cols + c];
                let ch = char::from_u32(0x2800 + bits as u32).unwrap_or(' ');
                out.push(ch);
            }
            out.push('\n');
        }
        out.push_str(&format!("  {:>width$} └{}\n", "", "─".repeat(cols), width = lbl_w));
    } else {
        let mut grid = vec![vec![' '; cols]; rows];
        let plot_ascii = |series: &[i64], ch: char, grid: &mut [Vec<char>]| {
            let n = series.len();
            if n == 0 {
                return;
            }
            for (i, &val) in series.iter().enumerate() {
                let x = if n == 1 {
                    cols / 2
                } else {
                    ((i as f64 / (n - 1) as f64) * (cols - 1) as f64).round() as usize
                }
                .min(cols - 1);
                let norm = ((val - lo) as f64 / span).clamp(0.0, 1.0);
                let y = ((1.0 - norm) * (rows - 1) as f64).round() as usize;
                grid[y.min(rows - 1)][x] = ch;
            }
        };
        if !following.is_empty() && following.iter().any(|&v| v > 0) {
            plot_ascii(following, '+', &mut grid);
        }
        plot_ascii(followers, '*', &mut grid);
        for (r, row) in grid.iter().enumerate() {
            let y_lbl = if r == 0 {
                lbl_hi.as_str()
            } else if r == rows / 2 {
                lbl_mid.as_str()
            } else if r + 1 == rows {
                lbl_lo.as_str()
            } else {
                ""
            };
            let line: String = row.iter().collect();
            out.push_str(&format!("  {:>width$} |{}\n", y_lbl, line, width = lbl_w));
        }
        out.push_str(&format!("  {:>width$} +{}+\n", "", "-".repeat(cols), width = lbl_w));
    }

    // X-axis date ticks (start / mid / end)
    let fmt_ts = |s: &str| -> String {
        if s.len() >= 16 {
            s[5..16].replace('T', " ")
        } else {
            s.chars().take(10).collect()
        }
    };
    if !timestamps.is_empty() {
        let t_start = fmt_ts(timestamps.first().map(String::as_str).unwrap_or(""));
        let t_mid = fmt_ts(timestamps.get(timestamps.len() / 2).map(String::as_str).unwrap_or(""));
        let t_end = fmt_ts(timestamps.last().map(String::as_str).unwrap_or(""));
        let pad_left = " ".repeat(lbl_w + 3);
        if cols >= t_start.len() + t_mid.len() + t_end.len() + 4 {
            let rem = cols.saturating_sub(t_start.len() + t_mid.len() + t_end.len());
            let gap1 = rem / 2;
            let gap2 = rem - gap1;
            out.push_str(&format!(
                "{}{}{}{}{}{}\n",
                pad_left,
                t_start,
                " ".repeat(gap1),
                t_mid,
                " ".repeat(gap2),
                t_end
            ));
        } else {
            let rem = cols.saturating_sub(t_start.len() + t_end.len()).max(1);
            out.push_str(&format!("{}{}{}{}\n", pad_left, t_start, " ".repeat(rem), t_end));
        }
    }
    out
}

fn set_braille_dot(grid: &mut [u8], cols: usize, px: usize, py: usize) {
    let col = px / 2;
    let row = py / 4;
    let dx = px % 2;
    let dy = py % 4;
    let bit = match (dx, dy) {
        (0, 0) => 0x01,
        (0, 1) => 0x02,
        (0, 2) => 0x04,
        (0, 3) => 0x40,
        (1, 0) => 0x08,
        (1, 1) => 0x10,
        (1, 2) => 0x20,
        (1, 3) => 0x80,
        _ => 0,
    };
    if let Some(cell) = grid.get_mut(row * cols + col) {
        *cell |= bit;
    }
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
