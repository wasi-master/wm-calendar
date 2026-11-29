//! The week and the day: hours down the side, a column a day, events as cards over the hours
//! they take, to half a row. Events over several days are bars above the hours.

use chrono::{Datelike, NaiveDate, NaiveDateTime, Timelike};
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::style::Modifier;

use crate::app::App;
use crate::fmt;
use crate::ui::icons::Icon;
use crate::ui::kit::{bg_at, bold, edges, fill, lanes, pill, put, put_mod, set, soft, Card};
use crate::ui::theme::mix;
use crate::ui::{event_title, faded, now, spans, struck, Hit, Hits};

/// Minutes from the day's start to `t`, held to the day `d`.
fn minute_of(t: NaiveDateTime, d: NaiveDate) -> i32 {
    if t.date() < d {
        0
    } else if t.date() > d {
        24 * 60
    } else {
        (t.hour() * 60 + t.minute()) as i32
    }
}

/// The half rows a card takes, from its first minute and its last: at least one whole row, so
/// there is always room for its title.
pub fn card_rows(from: i32, to: i32, halves_per_hour: i32) -> (i32, i32) {
    let h0 = (from * halves_per_hour).div_euclid(60);
    let h1 = (to * halves_per_hour + 59).div_euclid(60).max(h0 + 1);
    if h1 / 2 > (h0 + 1) / 2 {
        (h0, h1)
    } else {
        let row = h0.div_euclid(2);
        (row * 2, row * 2 + 2)
    }
}

pub fn draw(buf: &mut Buffer, area: Rect, app: &App, days: u16, hits: &mut Hits) {
    let theme = app.theme;
    let h24 = app.h24();
    let gutter = 7u16;
    if area.width < gutter + 14 || area.height < 5 {
        return;
    }
    let n = days as usize;
    let start = if days == 7 { fmt::week_start(app.cursor, app.status.week_start()) } else { app.cursor };
    let (today, now) = (app.today(), now());
    let xs = edges(area.x + gutter, area.width - gutter, days);
    let day_of = |c: usize| fmt::add_days(start, c as i64);
    let col = |c: usize| {
        let w = xs[c + 1] - xs[c];
        (xs[c], if w > 5 && days > 1 { w - 1 } else { w })
    };
    let lists: Vec<Vec<usize>> = (0..n).map(|c| app.day_events(day_of(c))).collect();
    let chosen_here = |c: usize, i: usize| day_of(c) == app.cursor && lists[c].get(app.sel) == Some(&i);

    // The bars' height: as many rows as they need, three at most, and fewer on a short screen.
    let bars = spans::row(app, start, n);
    let lanes_needed = bars.iter().map(|s| s.lane + 1).max().unwrap_or(0);
    let bar_rows = lanes_needed.min(if area.height >= 14 { 3 } else { 1 });
    let shown = if lanes_needed > bar_rows { bar_rows.saturating_sub(1) } else { bar_rows };
    let gap = u16::from(area.height >= 20);
    let bars_y = area.y + 1 + gap;
    let grid = {
        let top = bars_y + bar_rows as u16 + if bar_rows > 0 { gap } else { 0 };
        Rect::new(area.x, top, area.width, area.bottom().saturating_sub(top))
    };

    // The columns behind everything: today's and the chosen day's are tinted.
    for c in 0..n {
        let (x, w) = col(c);
        let d = day_of(c);
        hits.push((Rect::new(x, area.y, w, area.height), Hit::Day(d)));
        if days > 1 {
            let tint = if d == today {
                Some(0.08)
            } else if d == app.cursor {
                Some(0.04)
            } else {
                None
            };
            if let Some(t) = tint {
                fill(buf, Rect::new(x, area.y, w, area.height), mix(theme.bg, theme.accent, t));
            }
        }
    }

    // Day names.
    for c in 0..n {
        let (x, w) = col(c);
        let d = day_of(c);
        let name = if days == 1 { d.format("%A").to_string() } else { fmt::weekday_short(d.weekday()).to_string() };
        let mark = if d == today || d == app.cursor { theme.accent } else { theme.faint };
        let used = if w >= 8 { bold(buf, x + 1, area.y, &name, w - 1, mark) + 1 } else { 0 };
        let num = d.day().to_string();
        if d == today {
            pill(buf, &app.icons, x + used + u16::from(used > 0), area.y, &num, theme.on(theme.accent), theme.accent);
        } else {
            bold(buf, x + 1 + used, area.y, &num, w.saturating_sub(used + 1), if d == app.cursor { theme.accent } else { theme.text });
        }
    }

    for s in bars.iter().filter(|s| s.lane < shown) {
        let e = &app.events[s.event];
        let (x0, (last_x, last_w)) = (col(s.from).0, col(s.to));
        let (y, w) = (bars_y + s.lane as u16, last_x + last_w - col(s.from).0);
        let chosen = (s.from..=s.to).any(|c| chosen_here(c, s.event));
        let card = Card { color: theme.cal(e.color), chosen, faded: faded(e, now), struck: struck(e) };
        let colors = card.colors(&theme, theme.bg);
        let (left, right) = if chosen || card.faded { (colors.fill, colors.fill) } else { theme.bar(card.color) };
        for k in 0..w {
            fill(buf, Rect::new(x0 + k, y, 1, 1), mix(left, right, k as f32 / w.max(1) as f32));
        }
        set(buf, x0, y, if s.before { "◂" } else { "▎" }, colors.edge);
        if s.after && w > 3 {
            set(buf, x0 + w - 1, y, "▸", colors.edge);
        }
        put_mod(buf, x0 + 1, y, &event_title(app, e), w.saturating_sub(if s.after { 2 } else { 1 }), colors.head, card.modifier() | Modifier::BOLD);
        for c in s.from..=s.to {
            if let Some(k) = lists[c].iter().position(|&i| i == s.event) {
                let (x, w) = col(c);
                hits.push((Rect::new(x, y, w, 1), Hit::Event(day_of(c), k)));
            }
        }
    }
    if shown < bar_rows {
        for c in 0..n {
            let more = bars.iter().filter(|s| s.lane >= shown && s.from <= c && c <= s.to).count();
            if more > 0 {
                let (x, w) = col(c);
                put(buf, x + 1, bars_y + shown as u16, &format!("+{more} more"), w.saturating_sub(1), theme.muted);
            }
        }
    }

    // The hours.
    if grid.height < 2 {
        return;
    }
    let rows = grid.height as u32;
    let per_hour: u32 = match rows {
        64.. => 4,
        24.. => 2,
        _ => 1,
    };
    let visible = (rows / per_hour).clamp(1, 24);
    app.grid_hours.set(visible);
    let top_hour = app.grid_top.get().min(24 - visible);
    let halves = per_hour as i32 * 2;
    let origin = grid.y as i32 * 2 - top_hour as i32 * halves;
    for h in top_hour..24 {
        let y = grid.y + ((h - top_hour) * per_hour) as u16;
        if y >= grid.bottom() {
            break;
        }
        let label = fmt::hour_label(h, h24);
        put(buf, area.x + (gutter - 2).saturating_sub(label.chars().count() as u16), y, &label, gutter, theme.faint);
        for x in xs[0]..xs[n] {
            let under = bg_at(buf, x, y, theme.bg);
            set(buf, x, y, "▔", theme.line(under));
        }
    }

    // Now: a line across today, and the time beside it.
    if let Some(c) = (0..n).find(|&c| day_of(c) == today) {
        let half = origin + minute_of(now, today) * halves / 60;
        let y = half.div_euclid(2);
        if y >= grid.y as i32 && y < grid.bottom() as i32 {
            let y = y as u16;
            let (x, w) = col(c);
            // Which of three heights in its row the time falls nearest.
            let part = (minute_of(now, today) * per_hour as i32 * 3 / 60).rem_euclid(3);
            let line = ["▔", "━", "▁"][part as usize];
            for cx in x..x + w {
                set(buf, cx, y, line, theme.red);
            }
            let label = fmt::hm(now, h24);
            let label = label.trim_end_matches(['a', 'p', 'm']);
            fill(buf, Rect::new(area.x, y, gutter - 1, 1), theme.bg);
            pill(buf, &app.icons, area.x, y, label, theme.on(theme.red), theme.red);
        }
    }

    // The events, side by side where they overlap.
    for c in 0..n {
        let d = day_of(c);
        let (x, w) = col(c);
        let timed: Vec<(usize, usize)> = lists[c].iter().copied().enumerate().filter(|(_, i)| !spans::is_bar(&app.events[*i])).collect();
        let at: Vec<(i32, i32)> = timed
            .iter()
            .map(|(_, i)| {
                let e = &app.events[*i];
                let (from, to) = (minute_of(e.s, d), minute_of(e.e, d));
                let (h0, h1) = card_rows(from, to.max(from + 1), halves);
                (h0 + origin, h1 + origin)
            })
            .collect();
        for (((k, i), (h0, h1)), (lane, count)) in timed.iter().zip(&at).zip(lanes(&at)) {
            let count = count.min(w as usize).max(1) as u16;
            let lane = (lane as u16).min(count - 1);
            let (a, b) = (x + w * lane / count, x + w * (lane + 1) / count);
            // A column between cards side by side, where there is one to spare.
            let cw = if lane + 1 < count && b - a > 3 { b - a - 1 } else { b - a };
            card(buf, Rect::new(a, 0, cw, 0), (*h0, *h1), grid, app, *i, chosen_here(c, *i));
            let (y0, y1) = ((h0.div_euclid(2)).max(grid.y as i32), ((h1 + 1).div_euclid(2)).min(grid.bottom() as i32));
            if y1 > y0 {
                hits.push((Rect::new(a, y0 as u16, cw, (y1 - y0) as u16), Hit::Event(d, *k)));
            }
        }
    }
}

/// An event's card: its title, then its time and its place where there is room.
fn card(buf: &mut Buffer, at: Rect, (h0, h1): (i32, i32), clip: Rect, app: &App, i: usize, chosen: bool) {
    let theme = app.theme;
    let e = &app.events[i];
    let card = Card { color: theme.cal(e.color), chosen, faded: faded(e, now()), struck: struck(e) };
    let (first, last) = ((h0 + 1).div_euclid(2).max(clip.y as i32), h1.div_euclid(2).min(clip.bottom() as i32));
    let under = bg_at(buf, at.x, first.clamp(0, u16::MAX as i32) as u16, theme.bg);
    let colors = card.colors(&theme, under);
    soft(buf, at.x, at.width, h0, h1, clip, colors.fill);
    if last <= first {
        return;
    }
    for y in first..last {
        set(buf, at.x, y as u16, "▎", colors.edge);
    }
    let pad = u16::from(at.width > 12);
    let (x, w) = (at.x + 1 + pad, at.width.saturating_sub(1 + pad * 2));
    let (y, rows) = (first as u16, (last - first) as u16);
    let time = fmt::span_on(e, e.first, app.h24());
    let title = event_title(app, e);
    let bold_mod = card.modifier() | Modifier::BOLD;
    let used = put_mod(buf, x, y, &title, w, colors.head, bold_mod);
    if rows == 1 {
        // One row: the time after the title, when all of both fits.
        if used as usize + time.chars().count() + 2 <= w as usize {
            put(buf, x + used + 2, y, &time, w - used - 2, colors.sub);
        }
        return;
    }
    put(buf, x, y + 1, &time, w, colors.sub);
    if rows > 2 && !e.location.is_empty() {
        put(buf, x, y + 2, &app.icons.label(Icon::Where, &e.location), w, colors.sub);
    }
    if rows > 3 && e.recurring {
        put(buf, x, y + 3, &app.icons.label(Icon::Repeat, "repeats"), w, colors.sub);
    }
}

#[cfg(test)]
mod tests {
    use super::card_rows;

    #[test]
    fn cards_keep_to_the_hour_and_always_have_a_row() {
        // Two rows an hour: half a row is 15 minutes.
        assert_eq!(card_rows(9 * 60, 10 * 60, 4), (36, 40));
        assert_eq!(card_rows(9 * 60 + 15, 10 * 60 + 45, 4), (37, 43));
        assert_eq!(card_rows(9 * 60 + 30, 9 * 60 + 45, 4), (38, 40));
        for halves in [2, 4, 8] {
            for from in (0..24 * 60).step_by(5) {
                for len in [1, 5, 15, 30, 45, 60, 90] {
                    let (h0, h1) = card_rows(from, (from + len).min(24 * 60), halves);
                    assert!(h1 / 2 > (h0 + 1) / 2, "{from}+{len} at {halves}: {h0}..{h1}");
                    assert!(h0 >= 0 && h1 <= 24 * halves + 1);
                }
            }
        }
    }
}
