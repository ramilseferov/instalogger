use ratatui::style::{Color, Style};
use ratatui::text::{Line, Span};

/// Compact pure-Rust ISO/IEC 18004 QR Code encoder (Level M, Byte mode, Versions 1..10).
#[derive(Debug, Clone)]
pub struct QrMatrix {
    pub size: usize,
    modules: Vec<bool>,
}

impl QrMatrix {
    pub fn get(&self, x: usize, y: usize) -> bool {
        if x < self.size && y < self.size {
            self.modules[y * self.size + x]
        } else {
            false
        }
    }
}

struct VersionSpec {
    version: usize,
    total_codewords: usize,
    ec_per_block: usize,
    g1_blocks: usize,
    g1_data: usize,
    g2_blocks: usize,
    g2_data: usize,
    align: &'static [usize],
}

impl VersionSpec {
    fn data_capacity(&self) -> usize {
        self.g1_blocks * self.g1_data + self.g2_blocks * self.g2_data
    }
}

const VERSIONS: [VersionSpec; 10] = [
    VersionSpec { version: 1, total_codewords: 26, ec_per_block: 10, g1_blocks: 1, g1_data: 16, g2_blocks: 0, g2_data: 0, align: &[] },
    VersionSpec { version: 2, total_codewords: 44, ec_per_block: 16, g1_blocks: 1, g1_data: 28, g2_blocks: 0, g2_data: 0, align: &[6, 18] },
    VersionSpec { version: 3, total_codewords: 70, ec_per_block: 26, g1_blocks: 1, g1_data: 44, g2_blocks: 0, g2_data: 0, align: &[6, 22] },
    VersionSpec { version: 4, total_codewords: 100, ec_per_block: 18, g1_blocks: 2, g1_data: 32, g2_blocks: 0, g2_data: 0, align: &[6, 26] },
    VersionSpec { version: 5, total_codewords: 134, ec_per_block: 24, g1_blocks: 2, g1_data: 43, g2_blocks: 0, g2_data: 0, align: &[6, 30] },
    VersionSpec { version: 6, total_codewords: 172, ec_per_block: 16, g1_blocks: 4, g1_data: 27, g2_blocks: 0, g2_data: 0, align: &[6, 34] },
    VersionSpec { version: 7, total_codewords: 196, ec_per_block: 18, g1_blocks: 4, g1_data: 31, g2_blocks: 0, g2_data: 0, align: &[6, 22, 38] },
    VersionSpec { version: 8, total_codewords: 242, ec_per_block: 22, g1_blocks: 2, g1_data: 38, g2_blocks: 2, g2_data: 39, align: &[6, 24, 42] },
    VersionSpec { version: 9, total_codewords: 292, ec_per_block: 22, g1_blocks: 3, g1_data: 36, g2_blocks: 2, g2_data: 37, align: &[6, 26, 46] },
    VersionSpec { version: 10, total_codewords: 346, ec_per_block: 26, g1_blocks: 4, g1_data: 43, g2_blocks: 1, g2_data: 44, align: &[6, 28, 50] },
];

const VERSION_INFO_BITS: [u32; 4] = [0x07C94, 0x085BC, 0x09A99, 0x0A4D3];

fn gf_mul(mut a: u8, mut b: u8) -> u8 {
    let mut r = 0u8;
    for _ in 0..8 {
        if (b & 1) != 0 {
            r ^= a;
        }
        let hi = (a & 0x80) != 0;
        a <<= 1;
        if hi {
            a ^= 0x1D;
        }
        b >>= 1;
    }
    r
}

fn rs_generator_poly(degree: usize) -> Vec<u8> {
    let mut poly = vec![1u8];
    let mut root = 1u8;
    for _ in 0..degree {
        let mut next = vec![0u8; poly.len() + 1];
        for i in 0..poly.len() {
            next[i] ^= poly[i];
            next[i + 1] ^= gf_mul(poly[i], root);
        }
        poly = next;
        root = gf_mul(root, 2);
    }
    poly
}

fn rs_remainder(data: &[u8], degree: usize) -> Vec<u8> {
    let gen = rs_generator_poly(degree);
    let mut rem = vec![0u8; degree];
    for &byte in data {
        let factor = byte ^ rem[0];
        rem.rotate_left(1);
        rem[degree - 1] = 0;
        if factor != 0 {
            for j in 0..degree {
                rem[j] ^= gf_mul(gen[j + 1], factor);
            }
        }
    }
    rem
}

fn format_info_bits(mask: usize) -> u32 {
    let data: u32 = (0b00 << 3) | (mask as u32 & 0b111); // EC Level M = 00
    let mut rem = data << 10;
    for i in (10..=14).rev() {
        if ((rem >> i) & 1) != 0 {
            rem ^= 0x537 << (i - 10);
        }
    }
    ((data << 10) | rem) ^ 0x5412
}

struct BitBuf {
    bits: Vec<bool>,
}

impl BitBuf {
    fn new() -> Self {
        Self { bits: Vec::new() }
    }

    fn append(&mut self, val: u32, len: usize) {
        for i in (0..len).rev() {
            self.bits.push(((val >> i) & 1) != 0);
        }
    }
}

pub fn encode(text: &str) -> Result<QrMatrix, &'static str> {
    let bytes = text.as_bytes();
    let spec = VERSIONS
        .iter()
        .find(|s| {
            let count_bits = if s.version <= 9 { 8 } else { 16 };
            let needed_bits = 4 + count_bits + bytes.len() * 8;
            needed_bits <= s.data_capacity() * 8
        })
        .ok_or("Input too long for QR versions 1..10")?;

    let count_bits = if spec.version <= 9 { 8 } else { 16 };
    let mut bb = BitBuf::new();
    bb.append(0b0100, 4); // Byte mode
    bb.append(bytes.len() as u32, count_bits);
    for &b in bytes {
        bb.append(b as u32, 8);
    }

    let data_cap_bits = spec.data_capacity() * 8;
    let term_len = (data_cap_bits - bb.bits.len()).min(4);
    bb.append(0, term_len);
    while bb.bits.len() % 8 != 0 {
        bb.bits.push(false);
    }

    let mut data_cw = Vec::with_capacity(spec.data_capacity());
    for chunk in bb.bits.chunks(8) {
        let mut b = 0u8;
        for &bit in chunk {
            b = (b << 1) | u8::from(bit);
        }
        data_cw.push(b);
    }
    let pads = [0xECu8, 0x11u8];
    let mut pad_idx = 0;
    while data_cw.len() < spec.data_capacity() {
        data_cw.push(pads[pad_idx & 1]);
        pad_idx += 1;
    }

    let mut data_blocks: Vec<Vec<u8>> = Vec::new();
    let mut ec_blocks: Vec<Vec<u8>> = Vec::new();
    let mut offset = 0;
    for _ in 0..spec.g1_blocks {
        let blk = data_cw[offset..offset + spec.g1_data].to_vec();
        ec_blocks.push(rs_remainder(&blk, spec.ec_per_block));
        data_blocks.push(blk);
        offset += spec.g1_data;
    }
    for _ in 0..spec.g2_blocks {
        let blk = data_cw[offset..offset + spec.g2_data].to_vec();
        ec_blocks.push(rs_remainder(&blk, spec.ec_per_block));
        data_blocks.push(blk);
        offset += spec.g2_data;
    }

    let mut final_cw = Vec::with_capacity(spec.total_codewords);
    let max_data = spec.g1_data.max(spec.g2_data);
    for i in 0..max_data {
        for blk in &data_blocks {
            if i < blk.len() {
                final_cw.push(blk[i]);
            }
        }
    }
    for i in 0..spec.ec_per_block {
        for ec in &ec_blocks {
            final_cw.push(ec[i]);
        }
    }

    let size = spec.version * 4 + 17;
    let mut base = vec![false; size * size];
    let mut is_fn = vec![false; size * size];

    let set_fn = |x: isize, y: isize, dark: bool, base: &mut [bool], is_fn: &mut [bool]| {
        if x >= 0 && y >= 0 && (x as usize) < size && (y as usize) < size {
            let idx = (y as usize) * size + (x as usize);
            base[idx] = dark;
            is_fn[idx] = true;
        }
    };

    let draw_finder = |cx: isize, cy: isize, base: &mut [bool], is_fn: &mut [bool]| {
        for dy in -4..=4isize {
            for dx in -4..=4isize {
                let d = dx.abs().max(dy.abs());
                let dark = d != 2 && d != 4;
                set_fn(cx + dx, cy + dy, dark, base, is_fn);
            }
        }
    };

    draw_finder(3, 3, &mut base, &mut is_fn);
    draw_finder(size as isize - 4, 3, &mut base, &mut is_fn);
    draw_finder(3, size as isize - 4, &mut base, &mut is_fn);

    for i in 0..size {
        if !is_fn[6 * size + i] {
            set_fn(i as isize, 6, i % 2 == 0, &mut base, &mut is_fn);
        }
        if !is_fn[i * size + 6] {
            set_fn(6, i as isize, i % 2 == 0, &mut base, &mut is_fn);
        }
    }

    let n_align = spec.align.len();
    for (ai, &ay) in spec.align.iter().enumerate() {
        for (bi, &ax) in spec.align.iter().enumerate() {
            if (ai == 0 && bi == 0)
                || (ai == 0 && bi + 1 == n_align)
                || (ai + 1 == n_align && bi == 0)
            {
                continue;
            }
            for dy in -2..=2isize {
                for dx in -2..=2isize {
                    let d = dx.abs().max(dy.abs());
                    set_fn(ax as isize + dx, ay as isize + dy, d != 1, &mut base, &mut is_fn);
                }
            }
        }
    }

    // Reserve format info + dark module
    for i in 0..=5 {
        set_fn(8, i, false, &mut base, &mut is_fn);
        set_fn(i, 8, false, &mut base, &mut is_fn);
    }
    set_fn(8, 7, false, &mut base, &mut is_fn);
    set_fn(8, 8, false, &mut base, &mut is_fn);
    set_fn(7, 8, false, &mut base, &mut is_fn);
    for i in 0..8isize {
        set_fn(size as isize - 1 - i, 8, false, &mut base, &mut is_fn);
    }
    for i in 0..7isize {
        set_fn(8, size as isize - 7 + i, false, &mut base, &mut is_fn);
    }
    set_fn(8, size as isize - 8, true, &mut base, &mut is_fn);

    if spec.version >= 7 {
        let bits = VERSION_INFO_BITS[spec.version - 7];
        for i in 0..18 {
            let dark = ((bits >> i) & 1) != 0;
            let a = (size - 11 + (i % 3)) as isize;
            let b = (i / 3) as isize;
            set_fn(a, b, dark, &mut base, &mut is_fn);
            set_fn(b, a, dark, &mut base, &mut is_fn);
        }
    }

    // Place data bits in upward/downward 2-column zig-zag
    let mut bit_idx = 0usize;
    let total_bits = final_cw.len() * 8;
    let mut right = size as isize - 1;
    let mut upward = true;
    while right >= 1 {
        if right == 6 {
            right -= 1;
        }
        for step in 0..size {
            let y = if upward { size - 1 - step } else { step };
            for col_off in 0..2 {
                let x = (right - col_off) as usize;
                let idx = y * size + x;
                if !is_fn[idx] {
                    let dark = if bit_idx < total_bits {
                        ((final_cw[bit_idx >> 3] >> (7 - (bit_idx & 7))) & 1) != 0
                    } else {
                        false
                    };
                    base[idx] = dark;
                    bit_idx += 1;
                }
            }
        }
        upward = !upward;
        right -= 2;
    }

    let mut best_modules = base.clone();
    let mut best_penalty = u32::MAX;

    for mask in 0..8 {
        let mut candidate = base.clone();
        for y in 0..size {
            for x in 0..size {
                let idx = y * size + x;
                if !is_fn[idx] && mask_bit(mask, x, y) {
                    candidate[idx] = !candidate[idx];
                }
            }
        }
        apply_format_bits(&mut candidate, size, mask);
        let pen = penalty(&candidate, size);
        if pen < best_penalty {
            best_penalty = pen;
            best_modules = candidate;
        }
    }

    Ok(QrMatrix {
        size,
        modules: best_modules,
    })
}

fn mask_bit(mask: usize, x: usize, y: usize) -> bool {
    match mask {
        0 => (x + y) % 2 == 0,
        1 => y % 2 == 0,
        2 => x % 3 == 0,
        3 => (x + y) % 3 == 0,
        4 => ((y / 2) + (x / 3)) % 2 == 0,
        5 => ((x * y) % 2) + ((x * y) % 3) == 0,
        6 => (((x * y) % 2) + ((x * y) % 3)) % 2 == 0,
        _ => (((x + y) % 2) + ((x * y) % 3)) % 2 == 0,
    }
}

fn apply_format_bits(m: &mut [bool], size: usize, mask: usize) {
    let bits = format_info_bits(mask);
    let bit = |i: usize| ((bits >> i) & 1) != 0;
    for i in 0..=5 {
        m[i * size + 8] = bit(i);
    }
    m[7 * size + 8] = bit(6);
    m[8 * size + 8] = bit(7);
    m[8 * size + 7] = bit(8);
    for i in 9..15 {
        m[8 * size + (14 - i)] = bit(i);
    }
    for i in 0..8 {
        m[8 * size + (size - 1 - i)] = bit(i);
    }
    for i in 8..15 {
        m[(size - 15 + i) * size + 8] = bit(i);
    }
    m[(size - 8) * size + 8] = true;
}

fn penalty(m: &[bool], size: usize) -> u32 {
    let mut score = 0u32;
    for y in 0..size {
        let mut run = 1u32;
        for x in 1..size {
            if m[y * size + x] == m[y * size + x - 1] {
                run += 1;
            } else {
                if run >= 5 {
                    score += run - 2;
                }
                run = 1;
            }
        }
        if run >= 5 {
            score += run - 2;
        }
    }
    for x in 0..size {
        let mut run = 1u32;
        for y in 1..size {
            if m[y * size + x] == m[(y - 1) * size + x] {
                run += 1;
            } else {
                if run >= 5 {
                    score += run - 2;
                }
                run = 1;
            }
        }
        if run >= 5 {
            score += run - 2;
        }
    }
    for y in 0..size - 1 {
        for x in 0..size - 1 {
            let v = m[y * size + x];
            if v == m[y * size + x + 1]
                && v == m[(y + 1) * size + x]
                && v == m[(y + 1) * size + x + 1]
            {
                score += 3;
            }
        }
    }
    let dark = m.iter().filter(|&&b| b).count();
    let total = size * size;
    let k = ((dark as isize * 20 - total as isize * 10).unsigned_abs() / total) as u32;
    score + k * 10
}

/// Renders the QR matrix into compact high-contrast Ratatui half-block lines
/// (black modules on white quiet zone so phone cameras scan reliably).
pub fn render_tui_lines(matrix: &QrMatrix, unicode: bool) -> Vec<Line<'static>> {
    let quiet = 1usize;
    let total = matrix.size + quiet * 2;
    let is_dark = |x: usize, y: usize| -> bool {
        if x < quiet || y < quiet || x >= quiet + matrix.size || y >= quiet + matrix.size {
            false
        } else {
            matrix.get(x - quiet, y - quiet)
        }
    };

    let style = Style::default().fg(Color::Black).bg(Color::White);
    let mut lines = Vec::new();
    if unicode {
        let mut y = 0;
        while y < total {
            let mut row = String::with_capacity(total * 3);
            for x in 0..total {
                let top = is_dark(x, y);
                let bot = if y + 1 < total { is_dark(x, y + 1) } else { false };
                row.push(match (top, bot) {
                    (true, true) => '█',
                    (true, false) => '▀',
                    (false, true) => '▄',
                    (false, false) => ' ',
                });
            }
            lines.push(Line::from(Span::styled(row, style)));
            y += 2;
        }
    } else {
        for y in 0..total {
            let mut row = String::with_capacity(total * 2);
            for x in 0..total {
                row.push_str(if is_dark(x, y) { "##" } else { "  " });
            }
            lines.push(Line::from(Span::styled(row, style)));
        }
    }
    lines
}

/// Renders the QR matrix for standard CLI output using compact half-block glyphs.
pub fn render_cli_lines(matrix: &QrMatrix, unicode: bool, ansi: bool) -> Vec<String> {
    let quiet = 1usize;
    let total = matrix.size + quiet * 2;
    let is_dark = |x: usize, y: usize| -> bool {
        if x < quiet || y < quiet || x >= quiet + matrix.size || y >= quiet + matrix.size {
            false
        } else {
            matrix.get(x - quiet, y - quiet)
        }
    };

    let mut rows = Vec::new();
    if unicode {
        let mut y = 0;
        while y < total {
            let mut row = String::with_capacity(total * 3);
            for x in 0..total {
                let top = is_dark(x, y);
                let bot = if y + 1 < total { is_dark(x, y + 1) } else { false };
                row.push(match (top, bot) {
                    (true, true) => '█',
                    (true, false) => '▀',
                    (false, true) => '▄',
                    (false, false) => ' ',
                });
            }
            if ansi {
                rows.push(format!("\x1b[30;47m{}\x1b[0m", row));
            } else {
                rows.push(row);
            }
            y += 2;
        }
    } else {
        for y in 0..total {
            let mut row = String::with_capacity(total * 2);
            for x in 0..total {
                row.push_str(if is_dark(x, y) { "##" } else { "  " });
            }
            rows.push(row);
        }
    }
    rows
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn encodes_instagram_url_with_valid_finder_patterns() {
        let m = encode("https://www.instagram.com/instagram/").expect("valid QR");
        assert!(m.size >= 25);
        assert!(m.get(0, 0));
        assert!(m.get(6, 0));
        assert!(m.get(0, 6));
        assert!(m.get(3, 3));
        assert!(!m.get(1, 1));
        assert!(m.get(m.size - 1, 0));
        assert!(m.get(0, m.size - 1));

        let tui_lines = render_tui_lines(&m, true);
        assert_eq!(tui_lines.len(), (m.size + 2).div_ceil(2));
    }
}
