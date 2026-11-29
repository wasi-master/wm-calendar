//! The year: twelve small months, each day shaded by how full it is (the core's digests).

use std::collections::HashMap;

use chrono::{Datelike, NaiveDate};
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;

use crate::app::App;
use crate::fmt;
use crate::model::{self, Digest};
use crate::ui::kit::{bold, fill, pill, pill_width, put};
use crate::ui::{event_title, Hit, Hits};

/// A small month: seven days of three columns; its name, the initials, and six weeks.
const W: u16 = 21;
const H: u16 = 8;

/// 0 for an empty day up to 4 for a full one: by busy hours, or by count for whole-day events.
fn level(d: &Digest) -> u8 {
    if d.count == 0 {
        return 0;
    }
    let by_time = match d.busy_minutes {
        ..=120 => 1,
        121..=300 => 2,
        301..=480 => 3,
        _ => 4,
    };
    let by_count = match d.count {
        1 => 1,
        2 | 3 => 2,
        4 | 5 => 3,
        _ => 4,
    };
    by_time.max(by_count)
}

/// How many months go side by side: whichever leaves the least of the screen empty, or where
/// twelve cannot fit, as many as the width takes.
pub fn columns(w: u16, h: u16) -> u16 {
    let wide = |c: u16| c * W + (c - 1) * 2;
    let best = [6u16, 4, 3, 2].into_iter().filter(|&c| wide(c) <= w && (12 / c) * H <= h + 1).max_by_key(|&c| (wide(c) as u32 * 1000 / w as u32).min((12 / c * H) as u32 * 1000 / h.max(1) as u32));
    best.unwrap_or_else(|| [6u16, 4, 3, 2].into_iter().find(|&c| wide(c) <= w).unwrap_or(1))
}

pub fn draw(buf: &mut Buffer, area: Rect, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    if area.width < W || area.height < 4 {
        return;
    }
    let year = app.cursor.year();
    let today = app.today();
    let ws = app.status.week_start();
    let by_day: HashMap<NaiveDate, &Digest> = app.digests.iter().filter_map(|d| model::parse_day(&d.date).map(|day| (day, d))).collect();

    // The last row is for the chosen day, with one above it where there is room.
    let foot = if area.height >= 20 { 2 } else { 1 };
    let body = Rect::new(area.x, area.y, area.width, area.height - foot);
    let cols = columns(body.width, body.height);
    let rows = 12 / cols;
    // What is left over goes between the months, so they fill the screen.
    let gap_x = (body.width - cols * W) / cols.max(2).saturating_sub(1).max(1);
    let gap_x = if cols == 1 { 0 } else { gap_x.min(12) };
    let left = body.x + (body.width - (cols * W + (cols - 1) * gap_x)) / 2;
    // Where not all rows fit, the one with the cursor's month is among them.
    let fit_rows = (body.height / H).clamp(1, rows);
    let gap_y = if fit_rows > 1 { (body.height.saturating_sub(fit_rows * H) / (fit_rows - 1)).min(4) } else { 0 };
    let cursor_row = app.cursor.month0() as u16 / cols;
    let first_row = if rows > fit_rows { cursor_row.saturating_sub(fit_rows - 1) } else { 0 };
    let used = fit_rows * (H + gap_y) - gap_y;
    let top = body.y + body.height.saturating_sub(used) / 2;

    for m in 0..12u16 {
        let (r, c) = (m / cols, m % cols);
        if r < first_row || r >= first_row + fit_rows {
            continue;
        }
        let x = left + c * (W + gap_x);
        let y = top + (r - first_row) * (H + gap_y);
        if y + 2 > body.bottom() {
            continue;
        }
        let Some(first) = NaiveDate::from_ymd_opt(year, m as u32 + 1, 1) else { continue };
        let here = app.cursor.month0() == m as u32;
        bold(buf, x, y, fmt::month_name(m as u32 + 1), W, if here { theme.accent } else { theme.text });
        let start = fmt::week_start(first, ws);
        for k in 0..7u16 {
            let d = fmt::add_days(start, k as i64);
            put(buf, x + k * 3, y + 1, &fmt::weekday_short(d.weekday())[..2], 2, theme.faint);
        }
        for n in 0..42u16 {
            let d = fmt::add_days(start, n as i64);
            let (cx, cy) = (x + n % 7 * 3, y + 2 + n / 7);
            if d.month() != first.month() || cy >= body.bottom() {
                continue;
            }
            let bg = theme.heat(by_day.get(&d).map(|g| level(g)).unwrap_or(0));
            let (fg, bg) = if d == app.cursor {
                (theme.bg, theme.text)
            } else if d == today {
                (theme.on(theme.red), theme.red)
            } else {
                (theme.on(bg), bg)
            };
            fill(buf, Rect::new(cx, cy, 2, 1), bg);
            let text = format!("{:>2}", d.day());
            if d == app.cursor || d == today {
                bold(buf, cx, cy, &text, 2, fg);
            } else {
                put(buf, cx, cy, &text, 2, fg);
            }
            hits.push((Rect::new(cx, cy, 3, 1), Hit::Day(d)));
        }
    }

    // The chosen day, and what the shades mean.
    let y = area.bottom() - 1;
    let mut end = area.right();
    if area.width >= 80 {
        let x = end - 20;
        put(buf, x, y, "less", 4, theme.faint);
        for l in 0..5u8 {
            fill(buf, Rect::new(x + 5 + l as u16 * 2, y, 2, 1), theme.heat(l));
        }
        put(buf, x + 16, y, "more", 4, theme.faint);
        end = x - 2;
    }
    let mut x = area.x + bold(buf, area.x, y, &fmt::day_short(app.cursor), area.width, theme.text) + 2;
    let list = app.day_events(app.cursor);
    if list.is_empty() {
        put(buf, x, y, "nothing", end.saturating_sub(x), theme.muted);
    }
    for (n, &i) in list.iter().enumerate() {
        let e = &app.events[i];
        let text = if e.all_day || e.first < app.cursor { event_title(app, e) } else { format!("{} {}", fmt::hm(e.s, app.h24()), event_title(app, e)) };
        let left = list.len() - n;
        // Room is kept for "+3", unless this is the last one.
        let need = pill_width(&text) + if left > 1 { 5 } else { 0 };
        if x + need > end {
            put(buf, x, y, &format!("+{left}"), end.saturating_sub(x), theme.muted);
            break;
        }
        let c = theme.cal(e.color);
        let chosen = n == app.sel;
        let (fg, bg) = if chosen { (theme.on(c), c) } else { (theme.ink(c), theme.tint(theme.bg, c, 0.28)) };
        let next = pill(buf, &app.icons, x, y, &text, fg, bg);
        hits.push((Rect::new(x, y, next - x, 1), Hit::Event(app.cursor, n)));
        x = next + 1;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn twelve_months_fit_where_they_can() {
        for w in 21..260u16 {
            for h in 4..80u16 {
                let c = columns(w, h);
                assert!(c * W + (c - 1) * 2 <= w && 12 % c == 0, "{w}x{h}: {c}");
            }
        }
        assert_eq!(columns(108, 34), 4);
        assert_eq!(columns(80, 40), 3);
        assert_eq!(columns(220, 20), 6);
    }
}
