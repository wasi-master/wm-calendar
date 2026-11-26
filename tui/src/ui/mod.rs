//! Drawing. Each view draws straight into the frame's buffer and notes, in `hits`, which
//! rectangle shows what, so a mouse click can be matched to a day or an event.

pub mod agenda;
pub mod editor;
pub mod grid;
pub mod input;
pub mod month;
pub mod panes;
pub mod popups;
pub mod year;

use chrono::NaiveDate;
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::style::{Color, Modifier, Style};
use ratatui::Frame;
use unicode_width::UnicodeWidthChar;

use crate::app::{App, View};
use crate::fmt;

/// What a spot on the screen stands for.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Hit {
    /// A day: a month cell, a year cell, a week column.
    Day(NaiveDate),
    /// An event shown on a day: the day and its place in that day's list.
    Event(NaiveDate, usize),
    /// A row of the agenda, by its place among the agenda's events.
    AgendaRow(usize),
    /// A view's tab.
    Tab(View),
    /// A row of the open pane (tasks, calendars).
    Row(usize),
    /// A row of the search results.
    Result(usize),
}

pub type Hits = Vec<(Rect, Hit)>;

/// Colours: calendar colours in truecolor where the terminal has it, else the nearest of 256.
#[derive(Debug, Clone, Copy)]
pub struct Theme {
    pub truecolor: bool,
}

impl Theme {
    pub fn detect() -> Theme {
        let forced = std::env::var("WMCAL_COLOR").unwrap_or_default();
        let truecolor = match forced.as_str() {
            "256" => false,
            "truecolor" | "24bit" => true,
            _ => matches!(std::env::var("COLORTERM").unwrap_or_default().as_str(), "truecolor" | "24bit"),
        };
        Theme { truecolor }
    }

    pub fn rgb(&self, r: u8, g: u8, b: u8) -> Color {
        if self.truecolor {
            Color::Rgb(r, g, b)
        } else {
            Color::Indexed(ansi256(r, g, b))
        }
    }

    /// A calendar's ARGB colour.
    pub fn cal(&self, argb: i64) -> Color {
        let (r, g, b) = split(argb);
        self.rgb(r, g, b)
    }

    /// Text that reads on a calendar colour: black on light ones, white on dark.
    pub fn on(&self, argb: i64) -> Color {
        let (r, g, b) = split(argb);
        let lum = 0.299 * r as f32 + 0.587 * g as f32 + 0.114 * b as f32;
        if lum > 150.0 {
            self.rgb(0, 0, 0)
        } else {
            self.rgb(255, 255, 255)
        }
    }

    pub fn accent(&self) -> Color {
        self.rgb(0x1E, 0x5B, 0xC6)
    }

    pub fn dim(&self) -> Style {
        Style::default().fg(self.rgb(0x80, 0x80, 0x80))
    }

    pub fn line(&self) -> Style {
        Style::default().fg(self.rgb(0x5A, 0x5A, 0x5A))
    }

    pub fn today(&self) -> Style {
        Style::default().fg(self.rgb(0xFF, 0xFF, 0xFF)).bg(self.rgb(0xD5, 0x00, 0x00)).add_modifier(Modifier::BOLD)
    }

    pub fn selected(&self) -> Style {
        Style::default().add_modifier(Modifier::REVERSED)
    }

    pub fn error(&self) -> Style {
        Style::default().fg(self.rgb(0xFF, 0x55, 0x55)).add_modifier(Modifier::BOLD)
    }

    /// A heat level, 0 (nothing) to 4 (a full day), for the year view.
    pub fn heat(&self, level: u8) -> Color {
        match level {
            0 => self.rgb(0x30, 0x30, 0x30),
            1 => self.rgb(0x0E, 0x44, 0x29),
            2 => self.rgb(0x00, 0x6D, 0x32),
            3 => self.rgb(0x26, 0xA6, 0x41),
            _ => self.rgb(0x39, 0xD3, 0x53),
        }
    }
}

fn split(argb: i64) -> (u8, u8, u8) {
    (((argb >> 16) & 0xFF) as u8, ((argb >> 8) & 0xFF) as u8, (argb & 0xFF) as u8)
}

/// The nearest colour of xterm's 256: the 6x6x6 cube or the grey ramp, whichever is closer.
pub fn ansi256(r: u8, g: u8, b: u8) -> u8 {
    let level = |v: u8| -> u8 {
        if v < 48 {
            0
        } else if v < 115 {
            1
        } else {
            (v - 35) / 40
        }
    };
    let steps = [0u8, 95, 135, 175, 215, 255];
    let (cr, cg, cb) = (level(r), level(g), level(b));
    let cube = 16 + 36 * cr + 6 * cg + cb;
    let dist = |x: u8, y: u8, z: u8| -> i32 {
        let (dx, dy, dz) = (x as i32 - r as i32, y as i32 - g as i32, z as i32 - b as i32);
        dx * dx + dy * dy + dz * dz
    };
    let cube_d = dist(steps[cr as usize], steps[cg as usize], steps[cb as usize]);
    let avg = (r as u32 + g as u32 + b as u32) / 3;
    let gi: u8 = if avg > 238 { 23 } else { (avg.saturating_sub(3) / 10).min(23) as u8 };
    let gv = 8 + 10 * gi;
    let grey_d = dist(gv, gv, gv);
    if grey_d < cube_d {
        232 + gi
    } else {
        cube
    }
}

/// The display width of `s`.
pub fn width(s: &str) -> usize {
    s.chars().map(|c| c.width().unwrap_or(0)).sum()
}

/// `s` cut to `w` columns, with "…" where it was cut.
pub fn fit(s: &str, w: usize) -> String {
    if width(s) <= w {
        return s.to_string();
    }
    if w == 0 {
        return String::new();
    }
    let mut out = String::new();
    let mut used = 0;
    for c in s.chars() {
        let cw = c.width().unwrap_or(0);
        if used + cw + 1 > w {
            break;
        }
        out.push(c);
        used += cw;
    }
    out.push('…');
    out
}

/// `s` cut or padded to exactly `w` columns.
pub fn pad(s: &str, w: usize) -> String {
    let mut out = fit(s, w);
    let n = width(&out);
    if n < w {
        out.push_str(&" ".repeat(w - n));
    }
    out
}

/// Writes `s` at (x, y), never past `max` columns or the buffer's edge.
pub fn put(buf: &mut Buffer, x: u16, y: u16, s: &str, max: u16, style: Style) {
    let area = buf.area;
    if y < area.y || y >= area.y + area.height || x < area.x || x >= area.x + area.width || max == 0 {
        return;
    }
    let room = (area.x + area.width - x).min(max) as usize;
    buf.set_stringn(x, y, s, room, style);
}

/// Fills `r` with `style` (and spaces).
pub fn fill(buf: &mut Buffer, r: Rect, style: Style) {
    let r = r.intersection(buf.area);
    for y in r.y..r.y + r.height {
        for x in r.x..r.x + r.width {
            if let Some(c) = buf.cell_mut((x, y)) {
                c.set_symbol(" ");
                c.set_style(style);
            }
        }
    }
}

/// Sets one cell's character and style.
pub fn set(buf: &mut Buffer, x: u16, y: u16, ch: &str, style: Style) {
    if let Some(c) = buf.cell_mut((x, y)) {
        c.set_symbol(ch);
        c.set_style(style);
    }
}

/// A rectangle of `w` by `h` in the middle of `area`, no bigger than it.
pub fn centered(w: u16, h: u16, area: Rect) -> Rect {
    let w = w.min(area.width);
    let h = h.min(area.height);
    Rect::new(area.x + (area.width - w) / 2, area.y + (area.height - h) / 2, w, h)
}

/// Splits `total` into `n` parts as evenly as whole columns allow; answers the n+1 edges.
pub fn edges(start: u16, total: u16, n: u16) -> Vec<u16> {
    (0..=n).map(|i| start + ((total as u32 * i as u32) / n.max(1) as u32) as u16).collect()
}

pub fn draw(f: &mut Frame, app: &App, hits: &mut Hits) {
    let area = f.area();
    let theme = app.theme;
    if area.width < 30 || area.height < 8 {
        let buf = f.buffer_mut();
        put(buf, area.x, area.y, "Make the window larger", area.width, theme.error());
        return;
    }
    let header = Rect::new(area.x, area.y, area.width, 1);
    let footer = Rect::new(area.x, area.y + area.height - 1, area.width, 1);
    let mut main = Rect::new(area.x, area.y + 1, area.width, area.height - 2);

    // A pane takes the right-hand side while it is open.
    if let Some(pane) = &app.pane {
        let w = 36u16.min(main.width / 2);
        let side = Rect::new(main.x + main.width - w, main.y, w, main.height);
        main.width -= w;
        panes::draw(f, side, app, pane, hits);
    }

    draw_header(f.buffer_mut(), header, app, hits);
    match app.view {
        View::Month => month::draw(f.buffer_mut(), main, app, hits),
        View::Week => grid::draw(f.buffer_mut(), main, app, 7, hits),
        View::Day => grid::draw(f.buffer_mut(), main, app, 1, hits),
        View::Agenda => agenda::draw(f.buffer_mut(), main, app, hits),
        View::Year => year::draw(f.buffer_mut(), main, app, hits),
    }
    draw_footer(f.buffer_mut(), footer, app);
    popups::draw(f, area, app, hits);
}

fn draw_header(buf: &mut Buffer, r: Rect, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    fill(buf, r, Style::default().bg(theme.rgb(0x20, 0x20, 0x20)));
    let mut x = r.x;
    for v in View::ALL {
        let label = format!(" {} {} ", v.key(), v.name());
        let w = width(&label) as u16;
        if x + w > r.x + r.width {
            break;
        }
        let style = if v == app.view {
            Style::default().fg(theme.rgb(255, 255, 255)).bg(theme.accent()).add_modifier(Modifier::BOLD)
        } else {
            Style::default().fg(theme.rgb(0xC0, 0xC0, 0xC0)).bg(theme.rgb(0x20, 0x20, 0x20))
        };
        put(buf, x, r.y, &label, w, style);
        hits.push((Rect::new(x, r.y, w, 1), Hit::Tab(v)));
        x += w;
    }
    let title = app.period_title();
    let tw = width(&title) as u16;
    if x + tw + 2 <= r.x + r.width {
        put(buf, r.x + r.width - tw - 1, r.y, &title, tw, Style::default().fg(theme.rgb(255, 255, 255)).bg(theme.rgb(0x20, 0x20, 0x20)).add_modifier(Modifier::BOLD));
    }
}

fn draw_footer(buf: &mut Buffer, r: Rect, app: &App) {
    let theme = app.theme;
    let bg = Style::default().bg(theme.rgb(0x20, 0x20, 0x20)).fg(theme.rgb(0xC0, 0xC0, 0xC0));
    fill(buf, r, bg);
    let right = app.sync_label();
    let rw = width(&right) as u16;
    let left_room = r.width.saturating_sub(rw + 2);
    match &app.message {
        Some(m) if m.error => put(buf, r.x + 1, r.y, &m.text, left_room, theme.error().bg(theme.rgb(0x20, 0x20, 0x20))),
        Some(m) => put(buf, r.x + 1, r.y, &m.text, left_room, bg.fg(theme.rgb(255, 255, 255))),
        None => put(buf, r.x + 1, r.y, &app.hint(), left_room, bg),
    }
    if rw > 0 && rw + 2 < r.width {
        put(buf, r.x + r.width - rw - 1, r.y, &right, rw, bg);
    }
}

/// The text of an event chip: "10:00 Title", or the title alone for a whole day.
pub fn chip_text(i: &crate::model::Instance, d: NaiveDate, h24: bool) -> String {
    let title = if i.title.is_empty() { "(no title)" } else { i.title.as_str() };
    let mark = if i.task { if i.done { "☑ " } else { "☐ " } } else { "" };
    if i.all_day || i.first < d {
        format!("{mark}{title}")
    } else {
        format!("{mark}{} {title}", fmt::hm(i.s, h24))
    }
}
