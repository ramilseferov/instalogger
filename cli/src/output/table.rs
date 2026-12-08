use unicode_width::{UnicodeWidthChar, UnicodeWidthStr};

use crate::output::OutputCtx;
use crate::theme::ansi_wrap;
use ratatui::style::{Modifier, Style};

#[derive(Debug, Clone)]
pub struct Column {
    pub title: String,
    pub min_width: usize,
    pub priority: u8, // 1 = always keep, 2 = medium+, 3 = wide only
    pub align_right: bool,
}

impl Column {
    pub fn new(title: &str, min_width: usize, priority: u8) -> Self {
        Self {
            title: title.to_string(),
            min_width,
            priority,
            align_right: false,
        }
    }

    pub fn right(mut self) -> Self {
        self.align_right = true;
        self
    }
}

/// Sanitizes arbitrary user/Instagram text so Termux/Android terminal emulators and
/// Ratatui's `unicode-width` cell calculator NEVER disagree on column widths:
/// - Strips Fitzpatrick skin-tone modifiers (`U+1F3FB..=U+1F3FF`) that otherwise leave `🟫` ghosts.
/// - Collapses ZWJ (`U+200D`) multi-emoji clusters (family/profession emojis) to their base glyph.
/// - Strips Variation Selectors (`U+FE0E`/`U+FE0F`), keycap combiners (`U+20E3`), and tag chars.
/// - Converts Regional Indicator flag pairs (`🇦🇿`) to `[AZ]`.
/// - Normalizes pictographs whose `unicode-width` is 1 (e.g. `👁`) but Android fonts draw as 2 cells.
pub fn sanitize_tui_text(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut chars = text.chars().peekable();
    let mut skip_next_zwj_part = false;

    while let Some(ch) = chars.next() {
        let cp = ch as u32;

        // Control chars / newlines / tabs -> single space
        if ch.is_control() {
            if matches!(ch, '\n' | '\r' | '\t') {
                out.push(' ');
            }
            skip_next_zwj_part = false;
            continue;
        }

        // ZWJ joins multiple emojis into 1 wide glyph on Termux while unicode-width sums each one:
        // drop the ZWJ and the joined codepoint(s) so cell width stays exact.
        if cp == 0x200D {
            skip_next_zwj_part = true;
            continue;
        }

        // Always strip skin-tone modifiers, variation selectors, ZWNJ, keycap combiner, tag block, soft hyphen
        if (0x1F3FB..=0x1F3FF).contains(&cp)
            || matches!(cp, 0xFE0E | 0xFE0F | 0x200C | 0x20E3 | 0x00AD)
            || (0xE0000..=0xE007F).contains(&cp)
        {
            continue;
        }

        if skip_next_zwj_part {
            skip_next_zwj_part = false;
            continue;
        }

        // Regional Indicator flag pairs (🇦🇿 -> [AZ])
        if (0x1F1E6..=0x1F1FF).contains(&cp) {
            if let Some(&next_ch) = chars.peek() {
                let next_cp = next_ch as u32;
                if (0x1F1E6..=0x1F1FF).contains(&next_cp) {
                    chars.next();
                    let a = ((cp - 0x1F1E6) as u8 + b'A') as char;
                    let b = ((next_cp - 0x1F1E6) as u8 + b'A') as char;
                    out.push('[');
                    out.push(a);
                    out.push(b);
                    out.push(']');
                    continue;
                }
            }
            continue;
        }

        // Pictographs / dingbats that unicode-width measures as 1 cell but Android emoji fonts draw as 2 cells
        // (preserve our intentional UI glyphs ✓ and ✕).
        let is_pictograph_block = (0x1F000..=0x1FAFF).contains(&cp)
            || ((0x2600..=0x27BF).contains(&cp) && !matches!(ch, '✓' | '✕'));
        let w = UnicodeWidthChar::width(ch).unwrap_or(0);
        if is_pictograph_block && w != 2 {
            out.push('•');
            continue;
        }

        // Drop stray zero-width combining marks that break cell alignment
        if w == 0 {
            continue;
        }

        out.push(ch);
    }

    out
}

pub fn truncate_display(text: &str, max_cols: usize) -> String {
    if max_cols == 0 {
        return String::new();
    }
    let clean = sanitize_tui_text(text);
    if UnicodeWidthStr::width(clean.as_str()) <= max_cols {
        return clean;
    }
    if max_cols <= 1 {
        return "…".to_string();
    }
    let mut out = String::new();
    let mut used = 0usize;
    let limit = max_cols - 1;
    for ch in clean.chars() {
        let w = UnicodeWidthChar::width(ch).unwrap_or(0);
        if used + w > limit {
            break;
        }
        out.push(ch);
        used += w;
    }
    out.push('…');
    out
}

pub fn pad_display(text: &str, width: usize, align_right: bool) -> String {
    let clean = truncate_display(text, width);
    let w = UnicodeWidthStr::width(clean.as_str());
    let pad = width.saturating_sub(w);
    if align_right {
        format!("{}{}", " ".repeat(pad), clean)
    } else {
        format!("{}{}", clean, " ".repeat(pad))
    }
}

/// Renders either an adaptive table (`width >= 65`) or clean mobile-friendly stacked cards (`width < 65`).
pub fn render_responsive(ctx: &OutputCtx, columns: &[Column], rows: &[Vec<String>]) -> String {
    if rows.is_empty() {
        return String::new();
    }
    let width = ctx.width as usize;
    if width < 65 {
        return render_cards(ctx, columns, rows);
    }

    let max_prio = if width >= 100 { 3 } else { 2 };
    let mut active_indices: Vec<usize> = columns
        .iter()
        .enumerate()
        .filter(|(_, c)| c.priority <= max_prio)
        .map(|(i, _)| i)
        .collect();
    if active_indices.is_empty() {
        active_indices = (0..columns.len()).collect();
    }

    // Measure natural widths
    let mut widths: Vec<usize> = active_indices
        .iter()
        .map(|&idx| {
            let mut w = UnicodeWidthStr::width(columns[idx].title.as_str()).max(columns[idx].min_width);
            for row in rows {
                if let Some(cell) = row.get(idx) {
                    w = w.max(UnicodeWidthStr::width(cell.as_str()));
                }
            }
            w.min(36)
        })
        .collect();

    // Fit strictly within terminal width
    let sep_total = widths.len().saturating_sub(1) * 2;
    let budget = width.saturating_sub(sep_total + 2);
    let mut sum: usize = widths.iter().sum();
    while sum > budget && widths.len() > 1 {
        // Shrink widest flexible column first
        if let Some((i, max_w)) = widths.iter().enumerate().max_by_key(|(_, &w)| w) {
            let min_w = columns[active_indices[i]].min_width.min(8);
            if *max_w > min_w {
                widths[i] -= 1;
                sum -= 1;
                continue;
            }
        }
        // Drop rightmost lowest-priority column if still overflowing
        active_indices.pop();
        widths.pop();
        sum = widths.iter().sum();
    }

    let p = ctx.palette();
    let mut out = String::new();
    let mut header_cells = Vec::new();
    for (pos, &col_idx) in active_indices.iter().enumerate() {
        let cell = pad_display(&columns[col_idx].title, widths[pos], columns[col_idx].align_right);
        header_cells.push(cell);
    }
    let header_line = format!("  {}", header_cells.join("  "));
    if ctx.caps.ansi_enabled() {
        out.push_str(&ansi_wrap(
            &header_line,
            Style::default().fg(p.text_muted).add_modifier(Modifier::BOLD),
        ));
    } else {
        out.push_str(&header_line);
    }
    out.push('\n');

    let rule_char = if p.unicode { "─" } else { "-" };
    let rule_len = (widths.iter().sum::<usize>() + widths.len().saturating_sub(1) * 2)
        .min(width.saturating_sub(2));
    let rule = format!("  {}", rule_char.repeat(rule_len));
    if ctx.caps.ansi_enabled() {
        out.push_str(&ansi_wrap(&rule, p.style_muted()));
    } else {
        out.push_str(&rule);
    }
    out.push('\n');

    for row in rows {
        let mut cells = Vec::new();
        for (pos, &col_idx) in active_indices.iter().enumerate() {
            let raw = row.get(col_idx).map(|s| s.as_str()).unwrap_or("");
            cells.push(pad_display(raw, widths[pos], columns[col_idx].align_right));
        }
        out.push_str("  ");
        out.push_str(&cells.join("  "));
        out.push('\n');
    }
    out
}

fn render_cards(ctx: &OutputCtx, columns: &[Column], rows: &[Vec<String>]) -> String {
    let p = ctx.palette();
    let max_w = (ctx.width as usize).saturating_sub(4).max(20);
    let sep = if p.unicode { "─" } else { "-" };
    let mut out = String::new();
    for (idx, row) in rows.iter().enumerate() {
        if idx > 0 {
            let line = format!("  {}", sep.repeat(max_w.min(44)));
            if ctx.caps.ansi_enabled() {
                out.push_str(&ansi_wrap(&line, p.style_muted()));
            } else {
                out.push_str(&line);
            }
            out.push('\n');
        }
        if let Some(primary) = row.first() {
            let title = truncate_display(primary, max_w);
            if ctx.caps.ansi_enabled() {
                out.push_str(&format!(
                    "  {}\n",
                    ansi_wrap(&title, Style::default().fg(p.text_primary).add_modifier(Modifier::BOLD))
                ));
            } else {
                out.push_str(&format!("  {}\n", title));
            }
        }
        let mut meta_parts = Vec::new();
        for (col_idx, col) in columns.iter().enumerate().skip(1) {
            if let Some(val) = row.get(col_idx) {
                if !val.trim().is_empty() && val.trim() != "-" {
                    meta_parts.push(format!("{}: {}", col.title, val));
                }
            }
        }
        // Pack meta pairs onto lines respecting narrow width
        let mut current = String::new();
        for part in meta_parts {
            let candidate = if current.is_empty() {
                part.clone()
            } else {
                format!("{} · {}", current, part)
            };
            if UnicodeWidthStr::width(candidate.as_str()) > max_w && !current.is_empty() {
                out.push_str("    ");
                out.push_str(&truncate_display(&current, max_w));
                out.push('\n');
                current = part;
            } else {
                current = candidate;
            }
        }
        if !current.is_empty() {
            out.push_str("    ");
            out.push_str(&truncate_display(&current, max_w));
            out.push('\n');
        }
    }
    out
}
