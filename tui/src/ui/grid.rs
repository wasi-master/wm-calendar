//! The week and the day: hours down the side, a column a day, events as blocks over the hours
//! they take. Whole-day and multi-day events sit in a strip above.

use chrono::{Datelike, Local, NaiveDate, NaiveDateTime, Timelike};
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};

use crate::app::App;
use crate::fmt;
use crate::model::Instance;
use crate::ui::month::joint;
use crate::ui::{chip_text, edges, fill, pad, put, set, Hit, Hits};

/// Whether an event goes in the strip above the hours on day `d` rather than in the grid.
fn in_strip(e: &Instance) -> bool {
    e.all_day || e.first != e.last
}

/// Minutes from the day's start to `t`, held to the day `d`.
fn minute_of(t: NaiveDateTime, d: NaiveDate) -> u32 {
    if t.date() < d {
        0
    } else if t.date() > d {
        24 * 60
    } else {
        t.hour() * 60 + t.minute()
    }
}

pub fn draw(buf: &mut Buffer, area: Rect, app: &App, days: u16, hits: &mut Hits) {
    let theme = app.theme;
    let h24 = app.h24();
    let gutter: u16 = if h24 { 6 } else { 5 };
    if area.width < gutter + 10 || area.height < 6 {
        return;
    }
    let start = if days == 7 { fmt::week_start(app.cursor, app.status.week_start()) } else { app.cursor };
    let today = app.today();
    let xs = edges(area.x + gutter, area.width - gutter - 1, days);
    let line = theme.line();
    let bottom = area.y + area.height;
    let day_of = |c: usize| fmt::add_days(start, c as i64);

    // The strip's height: as many rows as the fullest day needs, three at most.
    let strip_rows = (0..days as usize)
        .map(|c| app.day_events(day_of(c)).into_iter().filter(|&i| in_strip(&app.events[i])).count())
        .max()
        .unwrap_or(0)
        .min(3) as u16;

    // Day names.
    let head_y = area.y;
    for c in 0..days as usize {
        let d = day_of(c);
        let x = xs[c] + 1;
        let w = xs[c + 1].saturating_sub(xs[c] + 1);
        let label = if days == 1 { fmt::day_long(d) } else { format!("{} {}", fmt::weekday_short(d.weekday()), d.day()) };
        let style = if d == today {
            theme.today()
        } else if d == app.cursor {
            Style::default().add_modifier(Modifier::BOLD | Modifier::UNDERLINED)
        } else {
            theme.dim()
        };
        put(buf, x, head_y, &pad(&label, w as usize), w, style);
        hits.push((Rect::new(x, head_y, w, 1), Hit::Day(d)));
    }

    // Whole days.
    for c in 0..days as usize {
        let d = day_of(c);
        let x = xs[c] + 1;
        let w = xs[c + 1].saturating_sub(xs[c] + 1);
        let list: Vec<(usize, usize)> = app.day_events(d).into_iter().enumerate().filter(|(_, i)| in_strip(&app.events[*i])).collect();
        let room = strip_rows as usize;
        let show = if list.len() > room { room.saturating_sub(1) } else { list.len() };
        for (row, (n, i)) in list.iter().take(show).enumerate() {
            let e = &app.events[*i];
            let y = head_y + 1 + row as u16;
            let mut style = Style::default().fg(theme.on(e.color)).bg(theme.cal(e.color));
            if d == app.cursor && *n == app.sel {
                style = style.add_modifier(Modifier::REVERSED | Modifier::BOLD);
            }
            put(buf, x, y, &pad(&chip_text(e, d, h24), w as usize), w, style);
            hits.push((Rect::new(x, y, w, 1), Hit::Event(d, *n)));
        }
        if list.len() > show && room > 0 {
            put(buf, x, head_y + room as u16, &format!("+{} more", list.len() - show), w, theme.dim());
        }
    }

    // The line under the strip.
    let sep_y = head_y + 1 + strip_rows;
    if sep_y >= bottom {
        return;
    }
    for x in area.x..=xs[days as usize] {
        let ci = xs.iter().position(|&v| v == x);
        let s = match ci {
            Some(ci) => joint(true, true, ci > 0 || x > area.x, ci < days as usize),
            None => "─",
        };
        set(buf, x, sep_y, s, line);
    }
    for y in head_y..sep_y {
        for &x in &xs {
            set(buf, x, y, "│", line);
        }
    }

    // The hours.
    let top_y = sep_y + 1;
    if top_y >= bottom {
        return;
    }
    let rows = (bottom - top_y) as u32;
    let per_hour: u32 = if rows >= 24 { 2 } else { 1 };
    let visible = (rows / per_hour).clamp(1, 24);
    app.grid_hours.set(visible);
    let top_hour = app.grid_top.get().min(24 - visible);
    let row_of = |minute: u32| -> i64 { top_y as i64 + ((minute as i64 - top_hour as i64 * 60) * per_hour as i64).div_euclid(60) };
    // The row after the one a minute falls in: where a block that ends then stops.
    let row_end = |minute: u32| -> i64 { top_y as i64 + ((minute as i64 - top_hour as i64 * 60) * per_hour as i64 + 59).div_euclid(60) };

    // The selected day's column, lightly shaded.
    if days > 1 {
        if let Some(c) = (0..days as usize).find(|&c| day_of(c) == app.cursor) {
            fill(buf, Rect::new(xs[c] + 1, top_y, xs[c + 1].saturating_sub(xs[c] + 1), bottom - top_y), Style::default().bg(theme.rgb(0x1C, 0x24, 0x33)));
        }
    }
    for r in 0..rows {
        let y = top_y + r as u16;
        let hour = top_hour + r / per_hour;
        let on_hour = r % per_hour == 0;
        if on_hour && hour < 24 {
            put(buf, area.x, y, &fmt::hour_label(hour, h24), gutter - 1, theme.dim());
            for c in 0..days as usize {
                for x in xs[c] + 1..xs[c + 1] {
                    if let Some(cell) = buf.cell_mut((x, y)) {
                        cell.set_symbol("┈");
                        cell.set_fg(theme.rgb(0x3A, 0x3A, 0x3A));
                    }
                }
            }
        }
        for &x in &xs {
            set(buf, x, y, "│", line);
        }
    }
    for c in 0..days as usize {
        hits.push((Rect::new(xs[c] + 1, top_y, xs[c + 1].saturating_sub(xs[c] + 1), bottom - top_y), Hit::Day(day_of(c))));
    }

    // Now, as a line across today.
    let now = Local::now().naive_local();
    if let Some(c) = (0..days as usize).find(|&c| day_of(c) == today) {
        let y = row_of(now.hour() * 60 + now.minute());
        if y >= top_y as i64 && y < bottom as i64 {
            let red = Style::default().fg(theme.rgb(0xFF, 0x40, 0x40));
            for x in xs[c] + 1..xs[c + 1] {
                set(buf, x, y as u16, "─", red);
            }
            set(buf, xs[c], y as u16, "●", red);
        }
    }

    // The events, side by side where they overlap.
    for c in 0..days as usize {
        let d = day_of(c);
        let col_x = xs[c] + 1;
        let col_w = xs[c + 1].saturating_sub(xs[c] + 1);
        if col_w == 0 {
            continue;
        }
        let list: Vec<(usize, usize)> = app.day_events(d).into_iter().enumerate().filter(|(_, i)| !in_strip(&app.events[*i])).collect();
        let mut lane_end: Vec<NaiveDateTime> = Vec::new();
        let mut lanes: Vec<usize> = Vec::with_capacity(list.len());
        for (_, i) in &list {
            let e = &app.events[*i];
            let end = if e.e > e.s { e.e } else { e.s + chrono::Duration::minutes(15) };
            match lane_end.iter().position(|&t| t <= e.s) {
                Some(l) => {
                    lane_end[l] = end;
                    lanes.push(l);
                }
                None => {
                    lane_end.push(end);
                    lanes.push(lane_end.len() - 1);
                }
            }
        }
        let lane_count = lane_end.len().max(1) as u16;
        let lane_w = (col_w / lane_count).max(1);
        for (k, (n, i)) in list.iter().enumerate() {
            let e = &app.events[*i];
            let lane = lanes[k] as u16;
            let x = col_x + (lane * lane_w).min(col_w.saturating_sub(1));
            let w = if lane + 1 == lane_count { col_w.saturating_sub(lane * lane_w) } else { lane_w };
            let w = w.max(1);
            let s_min = minute_of(e.s, d);
            let e_min = minute_of(e.e, d).max(s_min + 1);
            let y0 = row_of(s_min);
            let y1 = row_end(e_min).max(y0 + 1);
            let y0c = y0.max(top_y as i64);
            let y1c = y1.min(bottom as i64);
            if y1c <= y0c {
                continue;
            }
            let rect = Rect::new(x, y0c as u16, w, (y1c - y0c) as u16);
            let mut style = Style::default().fg(theme.on(e.color)).bg(theme.cal(e.color));
            let chosen = d == app.cursor && *n == app.sel;
            if chosen {
                style = style.add_modifier(Modifier::REVERSED | Modifier::BOLD);
            }
            if e.cancelled() || e.done {
                style = style.add_modifier(Modifier::CROSSED_OUT);
            }
            fill(buf, rect, style);
            let title = if e.title.is_empty() { "(no title)" } else { e.title.as_str() };
            let roomy = rect.height > 1 && w >= 12;
            let first = if roomy { fmt::span_on(e, d, h24) } else { format!("{} {}", fmt::hm(e.s, h24), title) };
            put(buf, rect.x, rect.y, &first, w, style.add_modifier(Modifier::BOLD));
            if roomy {
                put(buf, rect.x, rect.y + 1, title, w, style);
            }
            if rect.height > 2 && !e.location.is_empty() {
                put(buf, rect.x, rect.y + 2, &e.location, w, style);
            }
            hits.push((rect, Hit::Event(d, *n)));
        }
    }
}
