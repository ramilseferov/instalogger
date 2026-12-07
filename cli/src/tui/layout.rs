use ratatui::layout::{Constraint, Direction, Layout, Rect};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Breakpoint {
    Micro,   // < 38 cols or < 14 rows
    Compact, // 38..64 cols (Termux mobile portrait / narrow split)
    Medium,  // 65..99 cols (SSH 80x24 / laptop)
    Wide,    // >= 100 cols (desktop / wide split)
}

impl Breakpoint {
    pub fn classify(area: Rect) -> Self {
        if area.width < 38 || area.height < 14 {
            Self::Micro
        } else if area.width < 65 {
            Self::Compact
        } else if area.width < 100 {
            Self::Medium
        } else {
            Self::Wide
        }
    }
}

pub struct FrameZones {
    pub bp: Breakpoint,
    pub header: Rect,
    pub nav: Option<Rect>,
    pub main: Rect,
    pub inspector: Option<Rect>,
    pub footer: Rect,
}

pub fn split_frame(area: Rect, show_inspector: bool) -> FrameZones {
    let bp = Breakpoint::classify(area);
    match bp {
        Breakpoint::Micro => FrameZones {
            bp,
            header: Rect::default(),
            nav: None,
            main: area,
            inspector: None,
            footer: Rect::default(),
        },
        Breakpoint::Wide => {
            let vertical = Layout::default()
                .direction(Direction::Vertical)
                .constraints([Constraint::Min(8), Constraint::Length(1)])
                .split(area);
            let cols = if show_inspector && area.width >= 112 {
                Layout::default()
                    .direction(Direction::Horizontal)
                    .constraints([
                        Constraint::Length(22),
                        Constraint::Min(48),
                        Constraint::Length(34),
                    ])
                    .split(vertical[0])
            } else {
                Layout::default()
                    .direction(Direction::Horizontal)
                    .constraints([Constraint::Length(22), Constraint::Min(48)])
                    .split(vertical[0])
            };
            let right_split = Layout::default()
                .direction(Direction::Vertical)
                .constraints([Constraint::Length(2), Constraint::Min(6)])
                .split(cols[1]);
            FrameZones {
                bp,
                header: right_split[0],
                nav: Some(cols[0]),
                main: right_split[1],
                inspector: if show_inspector && area.width >= 112 {
                    Some(cols[2])
                } else {
                    None
                },
                footer: vertical[1],
            }
        }
        Breakpoint::Medium => {
            let vertical = Layout::default()
                .direction(Direction::Vertical)
                .constraints([
                    Constraint::Length(2),
                    Constraint::Length(2),
                    Constraint::Min(6),
                    Constraint::Length(1),
                ])
                .split(area);
            FrameZones {
                bp,
                header: vertical[0],
                nav: Some(vertical[1]),
                main: vertical[2],
                inspector: None,
                footer: vertical[3],
            }
        }
        Breakpoint::Compact => {
            let vertical = Layout::default()
                .direction(Direction::Vertical)
                .constraints([
                    Constraint::Length(1),
                    Constraint::Min(6),
                    Constraint::Length(1),
                ])
                .split(area);
            FrameZones {
                bp,
                header: vertical[0],
                nav: None,
                main: vertical[1],
                inspector: None,
                footer: vertical[2],
            }
        }
    }
}

pub fn centered_rect(percent_x: u16, height: u16, area: Rect) -> Rect {
    let w = ((area.width as u32 * percent_x as u32) / 100)
        .clamp(30.min(area.width as u32), area.width.saturating_sub(2).max(1) as u32) as u16;
    let h = height.min(area.height.saturating_sub(2).max(3));
    let x = area.x + area.width.saturating_sub(w) / 2;
    let y = area.y + area.height.saturating_sub(h) / 2;
    Rect::new(x, y, w, h)
}
