use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};

use super::{ansi_wrap, ColorTier, Palette, TerminalCaps};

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

fn lerp(a: f32, b: f32, t: f32) -> f32 {
    a + (b - a) * t
}

fn sample_icon_bg(nx: f32, ny: f32) -> (f32, f32, f32) {
    let t_lin = (nx * 0.42 + ny * 0.58).clamp(0.0, 1.0);
    let lin_stops: [(f32, (f32, f32, f32)); 5] = [
        (0.00, (58.0, 92.0, 214.0)),
        (0.28, (132.0, 54.0, 186.0)),
        (0.56, (206.0, 46.0, 118.0)),
        (0.82, (238.0, 68.0, 72.0)),
        (1.00, (249.0, 148.0, 46.0)),
    ];
    let (mut r, mut g, mut b) = (249.0, 148.0, 46.0);
    for w in lin_stops.windows(2) {
        let ((t0, c0), (t1, c1)) = (w[0], w[1]);
        if t_lin >= t0 && t_lin <= t1 {
            let f = (t_lin - t0) / (t1 - t0).max(1e-6);
            r = lerp(c0.0, c1.0, f);
            g = lerp(c0.1, c1.1, f);
            b = lerp(c0.2, c1.2, f);
            break;
        }
    }

    let t_rad = ((nx - 0.26).hypot(ny - 0.96) / 0.72).min(1.0);
    let rad_stops: [(f32, (f32, f32, f32, f32)); 4] = [
        (0.00, (254.0, 214.0, 92.0, 0.96)),
        (0.30, (248.0, 152.0, 24.0, 0.78)),
        (0.62, (238.0, 86.0, 36.0, 0.35)),
        (1.00, (230.0, 48.0, 60.0, 0.0)),
    ];
    let (mut rr, mut rg, mut rb, mut ra) = (0.0, 0.0, 0.0, 0.0);
    for w in rad_stops.windows(2) {
        let ((t0, c0), (t1, c1)) = (w[0], w[1]);
        if t_rad >= t0 && t_rad <= t1 {
            let f = (t_rad - t0) / (t1 - t0).max(1e-6);
            rr = lerp(c0.0, c1.0, f);
            rg = lerp(c0.1, c1.1, f);
            rb = lerp(c0.2, c1.2, f);
            ra = lerp(c0.3, c1.3, f);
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
    for (radius, open_deg) in [(r_outer, 44.0_f32), (r_inner, 46.0_f32)] {
        if (dist - radius).abs() <= thick * 0.52 {
            if angle >= open_deg || angle <= 2.0 {
                return true;
            }
            let rad = open_deg.to_radians();
            let ex = cx + radius * rad.sin();
            let ey = cy - radius * rad.cos();
            if (nx - ex).hypot(ny - ey) <= thick * 0.52 {
                return true;
            }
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
            let (mut r_acc, mut g_acc, mut b_acc) = (0.0_f32, 0.0_f32, 0.0_f32);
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
                row.push(Some((
                    lerp(r_acc / non_w, 255.0, blend).round().clamp(0.0, 255.0) as u8,
                    lerp(g_acc / non_w, 255.0, blend).round().clamp(0.0, 255.0) as u8,
                    lerp(b_acc / non_w, 255.0, blend).round().clamp(0.0, 255.0) as u8,
                )));
            }
        }
        grid.push(row);
    }
    grid
}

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

    let (px_w, px_h) = match size {
        LogoSize::Full => (19usize, 18usize),
        LogoSize::Compact | LogoSize::Mini => (15usize, 14usize),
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
                (Some(t), Some(b)) => spans.push(Span::styled(
                    "▀",
                    Style::default()
                        .fg(palette.quantize_rgb(t))
                        .bg(palette.quantize_rgb(b)),
                )),
                (Some(t), None) => spans.push(Span::styled(
                    "▀",
                    Style::default().fg(palette.quantize_rgb(t)),
                )),
                (None, Some(b)) => spans.push(Span::styled(
                    "▄",
                    Style::default().fg(palette.quantize_rgb(b)),
                )),
                (None, None) => spans.push(Span::raw(" ")),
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
