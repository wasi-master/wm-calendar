//! The parts every screen is drawn with: text, filled boxes placed to half a row, pills, keys,
//! event cards, scroll bars and popups' cards.

use crossterm::event::KeyCode;
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};
use unicode_width::{UnicodeWidthChar, UnicodeWidthStr};

use crate::ui::icons::Icons;
use crate::ui::theme::{color, mix, rgb_of, Rgb, Theme};
use crate::ui::{Hit, Hits};

/// The display width of `s`.
pub fn width(s: &str) -> usize {
    s.width()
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
    for c in s.chars() {
        out.push(c);
        if width(&out) + 1 > w {
            out.pop();
            break;
        }
    }
    out.push('…');
    out
}

/// `s` in lines of at most `w` columns, broken between words, or inside a word too long for one.
/// Its own line breaks are kept.
pub fn wrap(s: &str, w: usize) -> Vec<String> {
    let w = w.max(1);
    let mut out = Vec::new();
    for para in s.lines() {
        let mut line = String::new();
        for word in para.split(' ') {
            let gap = usize::from(!line.is_empty());
            if width(&line) + gap + width(word) <= w {
                if gap == 1 {
                    line.push(' ');
                }
                line.push_str(word);
                continue;
            }
            if !line.is_empty() {
                out.push(std::mem::take(&mut line));
            }
            for c in word.chars() {
                if width(&line) + c.width().unwrap_or(0) > w && !line.is_empty() {
                    out.push(std::mem::take(&mut line));
                }
                line.push(c);
            }
        }
        out.push(line);
    }
    out
}

/// Text over whatever background is already there, cut to `max` columns. Answers its width.
pub fn put(buf: &mut Buffer, x: u16, y: u16, s: &str, max: u16, fg: Rgb) -> u16 {
    put_mod(buf, x, y, s, max, fg, Modifier::empty())
}

pub fn bold(buf: &mut Buffer, x: u16, y: u16, s: &str, max: u16, fg: Rgb) -> u16 {
    put_mod(buf, x, y, s, max, fg, Modifier::BOLD)
}

pub fn put_mod(buf: &mut Buffer, x: u16, y: u16, s: &str, max: u16, fg: Rgb, m: Modifier) -> u16 {
    let area = buf.area;
    if y < area.y || y >= area.bottom() || x < area.x || x >= area.right() || max == 0 {
        return 0;
    }
    let room = (area.right() - x).min(max) as usize;
    let cut = fit(s, room);
    // A wide character clears the cell it covers, and what is drawn later still goes by the
    // background there.
    let under: Vec<_> = (x..x + room as u16).map(|x| buf[(x, y)].bg).collect();
    let (end, _) = buf.set_stringn(x, y, &cut, room, Style::default().fg(color(fg)).add_modifier(m));
    for (x, bg) in (x..end).zip(under) {
        buf[(x, y)].bg = bg;
    }
    end.saturating_sub(x)
}

/// One cell's character, over the background already there.
pub fn set(buf: &mut Buffer, x: u16, y: u16, ch: &str, fg: Rgb) {
    if let Some(c) = buf.cell_mut((x, y)) {
        c.set_symbol(ch).set_fg(color(fg));
    }
}

pub fn bg_at(buf: &Buffer, x: u16, y: u16, or: Rgb) -> Rgb {
    buf.cell((x, y)).map(|c| rgb_of(c.bg, or)).unwrap_or(or)
}

/// Clears `r` to one colour.
pub fn fill(buf: &mut Buffer, r: Rect, bg: Rgb) {
    let r = r.intersection(buf.area);
    for y in r.top()..r.bottom() {
        for x in r.left()..r.right() {
            if let Some(c) = buf.cell_mut((x, y)) {
                c.reset();
                c.set_bg(color(bg));
            }
        }
    }
}

/// Fills a box whose top and bottom fall on half rows: `h0..h1` counts half rows from the top
/// of the screen, held to `clip`.
pub fn soft(buf: &mut Buffer, x: u16, w: u16, h0: i32, h1: i32, clip: Rect, c: Rgb) {
    let clip = clip.intersection(buf.area);
    let (h0, h1) = (h0.max(clip.top() as i32 * 2), h1.min(clip.bottom() as i32 * 2));
    if h1 <= h0 {
        return;
    }
    for y in h0 / 2..(h1 + 1) / 2 {
        for cx in x.max(clip.left())..(x + w).min(clip.right()) {
            let Some(cell) = buf.cell_mut((cx, y as u16)) else { continue };
            let under = cell.bg;
            let (top, bottom) = (y * 2 >= h0, y * 2 + 1 < h1);
            cell.reset();
            match (top, bottom) {
                (true, true) => {
                    cell.set_bg(color(c));
                }
                (true, false) => {
                    cell.set_symbol("▀").set_fg(color(c)).set_bg(under);
                }
                _ => {
                    cell.set_symbol("▄").set_fg(color(c)).set_bg(under);
                }
            }
        }
    }
}

/// The columns a pill of `s` takes.
pub fn pill_width(s: &str) -> u16 {
    width(s) as u16 + 2
}

/// A word on its own background, with round ends where the font has them. Answers where it ends.
pub fn pill(buf: &mut Buffer, icons: &Icons, x: u16, y: u16, s: &str, fg: Rgb, bg: Rgb) -> u16 {
    let w = pill_width(s);
    let r = Rect::new(x, y, w, 1).intersection(buf.area);
    if r.width < w || r.height == 0 {
        return x + w;
    }
    match icons.caps() {
        Some((left, right)) => {
            set(buf, x, y, left, bg);
            set(buf, x + w - 1, y, right, bg);
            fill(buf, Rect::new(x + 1, y, w - 2, 1), bg);
        }
        None => fill(buf, r, bg),
    }
    bold(buf, x + 1, y, s, w - 2, fg);
    x + w
}

/// A key as it is shown and, where clicking it should press it, its code.
pub type KeyHint<'a> = (&'a str, &'a str, Option<KeyCode>);

/// Keys with what they do, along one row, as many as fit. Each can be clicked.
pub fn keys(buf: &mut Buffer, theme: &Theme, icons: &Icons, r: Rect, hints: &[KeyHint], hits: &mut Hits) {
    let under = bg_at(buf, r.x, r.y, theme.bg);
    let cap = mix(under, theme.text, 0.14);
    let mut x = r.x;
    for (key, what, code) in hints {
        let w = pill_width(key) + if what.is_empty() { 0 } else { width(what) as u16 + 1 };
        if x + w > r.right() {
            break;
        }
        let end = pill(buf, icons, x, r.y, key, theme.text, cap);
        put(buf, end + 1, r.y, what, r.right().saturating_sub(end + 1), theme.muted);
        if let Some(code) = code {
            hits.push((Rect::new(x, r.y, w, 1), Hit::Key(*code)));
        }
        x += w + 2;
    }
}

/// A scroll bar down the right edge of `r`, when there is more than fits.
pub fn scrollbar(buf: &mut Buffer, theme: &Theme, r: Rect, top: usize, room: usize, total: usize) {
    if total <= room || r.height == 0 || r.width == 0 {
        return;
    }
    let x = r.right() - 1;
    let under = bg_at(buf, x, r.y, theme.bg);
    let h = r.height as usize * 2;
    let size = (h * room / total).clamp(2, h);
    let start = (h - size) * top.min(total - room) / (total - room);
    for y in 0..r.height as usize {
        set(buf, x, r.y + y as u16, "▐", theme.line(under));
    }
    for half in start..start + size {
        let y = r.y + (half / 2) as u16;
        set(buf, x, y, "▐", mix(under, theme.text, 0.45));
    }
}

/// How an event's card looks.
#[derive(Clone, Copy)]
pub struct Card {
    /// The calendar's colour, as [`Theme::cal`] gives it.
    pub color: Rgb,
    pub chosen: bool,
    /// Over, done, or outside the month shown.
    pub faded: bool,
    pub struck: bool,
}

/// The colours of a card over `under`: its fill, its edge, its title and its small print.
pub struct CardColors {
    pub fill: Rgb,
    pub edge: Rgb,
    pub head: Rgb,
    pub sub: Rgb,
}

impl Card {
    pub fn colors(&self, theme: &Theme, under: Rgb) -> CardColors {
        let c = self.color;
        if self.chosen {
            let head = theme.on(c);
            return CardColors { fill: c, edge: mix(c, head, 0.65), head, sub: mix(head, c, 0.22) };
        }
        let fill = theme.tint(under, c, if self.faded { 0.14 } else { 0.28 });
        let ink = theme.ink(c);
        if self.faded {
            CardColors { fill, edge: mix(under, c, 0.6), head: mix(fill, ink, 0.66), sub: mix(fill, ink, 0.5) }
        } else {
            CardColors { fill, edge: c, head: ink, sub: if theme.truecolor { mix(fill, ink, 0.72) } else { ink } }
        }
    }

    pub fn modifier(&self) -> Modifier {
        if self.struck {
            Modifier::CROSSED_OUT
        } else {
            Modifier::empty()
        }
    }
}

/// A popup: a raised card with a shadow, tinted at its top by `tint`. Answers the room inside.
pub fn popup(buf: &mut Buffer, theme: &Theme, r: Rect, tint: Rgb) -> Rect {
    let shade = if theme.light { 0.25 } else { 0.6 };
    let shadow = Rect::new(r.x + 2, r.y + 1, r.width, r.height).intersection(buf.area);
    for y in shadow.top()..shadow.bottom() {
        for x in shadow.left()..shadow.right() {
            if let Some(c) = buf.cell_mut((x, y)) {
                let (fg, bg) = (rgb_of(c.fg, theme.text), rgb_of(c.bg, theme.bg));
                c.set_fg(color(mix(fg, (0, 0, 0), shade))).set_bg(color(mix(bg, (0, 0, 0), shade)));
            }
        }
    }
    for row in 0..r.height {
        let t = if theme.truecolor { (1.0 - row as f32 / 6.0).max(0.0) } else { 0.0 };
        fill(buf, Rect::new(r.x, r.y + row, r.width, 1), mix(theme.raised, tint, 0.24 * t));
    }
    let (px, py) = (if r.width > 30 { 3 } else { 1 }, u16::from(r.height > 8));
    Rect::new(r.x + px, r.y + py, r.width.saturating_sub(px * 2), r.height.saturating_sub(py * 2))
}

/// A row that can be chosen: its band, and the colour its text then has.
pub fn row(buf: &mut Buffer, theme: &Theme, r: Rect, chosen: bool) {
    if chosen {
        let under = bg_at(buf, r.x, r.y, theme.bg);
        fill(buf, r, theme.tint(under, theme.accent, 0.22));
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

/// Which of the lanes side by side each of `spans` (start and end, the end left out) takes, so
/// none that overlap share one, and how many lanes its group of overlapping spans needs.
pub fn lanes(spans: &[(i32, i32)]) -> Vec<(usize, usize)> {
    let mut order: Vec<usize> = (0..spans.len()).collect();
    order.sort_by_key(|&i| (spans[i].0, -spans[i].1));
    let mut out = vec![(0, 1); spans.len()];
    let mut group: Vec<usize> = Vec::new();
    let mut ends: Vec<i32> = Vec::new();
    for i in order {
        let (s, e) = spans[i];
        if ends.iter().all(|&end| end <= s) {
            for &g in &group {
                out[g].1 = ends.len();
            }
            group.clear();
            ends.clear();
        }
        let lane = match ends.iter().position(|&end| end <= s) {
            Some(l) => {
                ends[l] = e;
                l
            }
            None => {
                ends.push(e);
                ends.len() - 1
            }
        };
        out[i].0 = lane;
        group.push(i);
    }
    for &g in &group {
        out[g].1 = ends.len();
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wide_characters_keep_the_background() {
        let mut buf = Buffer::empty(Rect::new(0, 0, 8, 1));
        let bg = (10, 20, 30);
        fill(&mut buf, Rect::new(0, 0, 8, 1), bg);
        assert_eq!(put(&mut buf, 1, 0, "日本a", 6, (200, 200, 200)), 5);
        assert!(buf.content.iter().all(|c| c.bg == color(bg)));
    }

    #[test]
    fn text_is_cut_to_its_width() {
        assert_eq!(fit("Standup", 7), "Standup");
        assert_eq!(fit("Standup", 5), "Stan…");
        assert_eq!(fit("日本語", 4), "日…");
        assert_eq!(fit("abc", 0), "");
        assert_eq!(fit("abc", 1), "…");
    }

    #[test]
    fn text_wraps_between_words_and_keeps_its_line_breaks() {
        assert_eq!(wrap("one two three", 7), ["one two", "three"]);
        assert_eq!(wrap("a\n\nb", 10), ["a", "", "b"]);
        assert_eq!(wrap("abcdefgh ij", 3), ["abc", "def", "gh", "ij"]);
        assert_eq!(wrap("日本語です", 4), ["日本", "語で", "す"]);
        assert!(wrap("", 5).is_empty());
        for w in 0..12 {
            for l in wrap("the quick brown fox https://example.com/a/long/path 日本語", w) {
                assert!(width(&l) <= w.max(2), "{w}: {l}");
            }
        }
    }

    #[test]
    fn only_spans_that_overlap_share_the_width() {
        assert_eq!(lanes(&[(0, 4), (4, 8)]), [(0, 1), (0, 1)]);
        assert_eq!(lanes(&[(0, 4), (2, 6), (8, 9)]), [(0, 2), (1, 2), (0, 1)]);
        // The third fits under the first, in the same group.
        assert_eq!(lanes(&[(0, 2), (1, 6), (2, 4)]), [(0, 2), (1, 2), (0, 2)]);
        assert!(lanes(&[]).is_empty());
    }

    #[test]
    fn soft_boxes_stay_inside_the_screen_and_their_clip() {
        let area = Rect::new(0, 0, 6, 4);
        let mut buf = Buffer::empty(area);
        soft(&mut buf, 4, 10, -5, 30, area, (1, 2, 3));
        soft(&mut buf, 0, 2, 3, 5, area, (9, 9, 9));
        assert_eq!(buf[(0, 1)].symbol(), "▄");
        assert_eq!(buf[(0, 2)].symbol(), "▀");
        assert_eq!(buf[(0, 0)].symbol(), " ");
        assert_eq!(buf[(5, 3)].bg, color((1, 2, 3)));
        soft(&mut buf, 0, 2, 0, 8, Rect::new(0, 3, 6, 1), (7, 7, 7));
        assert_eq!(buf[(0, 0)].symbol(), " ");
        assert_eq!(buf[(0, 3)].bg, color((7, 7, 7)));
    }
}
