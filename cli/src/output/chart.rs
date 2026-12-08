use super::format_count;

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

    let (mut min_v, mut max_v) = (i64::MAX, i64::MIN);
    for &v in followers.iter().chain(following.iter()) {
        min_v = min_v.min(v);
        max_v = max_v.max(v);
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
            let n = series.len();
            if n == 0 {
                return;
            }
            let mut prev: Option<(usize, usize)> = None;
            for (i, &val) in series.iter().enumerate() {
                let x = if n == 1 {
                    px_w / 2
                } else {
                    ((i as f64 / (n - 1) as f64) * (px_w - 1) as f64).round() as usize
                }
                .min(px_w - 1);
                let norm = ((val - lo) as f64 / span).clamp(0.0, 1.0);
                let y = (((1.0 - norm) * (px_h - 1) as f64).round() as usize).min(px_h - 1);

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
        if following.iter().any(|&v| v > 0) {
            plot_series(following);
        }

        for r in 0..rows {
            let y_lbl = row_label(r, rows, &lbl_hi, &lbl_mid, &lbl_lo);
            out.push_str(&format!("  {:>width$} │", y_lbl, width = lbl_w));
            for c in 0..cols {
                let ch = char::from_u32(0x2800 + grid[r * cols + c] as u32).unwrap_or(' ');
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
                let y = (((1.0 - norm) * (rows - 1) as f64).round() as usize).min(rows - 1);
                grid[y][x] = ch;
            }
        };
        if following.iter().any(|&v| v > 0) {
            plot_ascii(following, '+', &mut grid);
        }
        plot_ascii(followers, '*', &mut grid);
        for (r, row) in grid.iter().enumerate() {
            let y_lbl = row_label(r, rows, &lbl_hi, &lbl_mid, &lbl_lo);
            let line: String = row.iter().collect();
            out.push_str(&format!("  {:>width$} |{}\n", y_lbl, line, width = lbl_w));
        }
        out.push_str(&format!("  {:>width$} +{}+\n", "", "-".repeat(cols), width = lbl_w));
    }

    if !timestamps.is_empty() {
        let fmt_ts = |s: &str| -> String {
            if s.len() >= 16 {
                s[5..16].replace('T', " ")
            } else {
                s.chars().take(10).collect()
            }
        };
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

fn row_label<'a>(r: usize, rows: usize, hi: &'a str, mid: &'a str, lo: &'a str) -> &'a str {
    if r == 0 {
        hi
    } else if r == rows / 2 {
        mid
    } else if r + 1 == rows {
        lo
    } else {
        ""
    }
}

fn set_braille_dot(grid: &mut [u8], cols: usize, px: usize, py: usize) {
    let col = px / 2;
    let row = py / 4;
    let bit = match (px % 2, py % 4) {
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
