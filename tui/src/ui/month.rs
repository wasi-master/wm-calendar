//! The month: six weeks in a grid of box lines, each day with its events as chips.

use chrono::{Datelike, NaiveDate};
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};

use crate::app::App;
use crate::fmt;
use crate::ui::{chip_text, edges, fill, pad, put, set, Hit, Hits};

/// The box character where lines meet, from which sides lines leave it.
pub fn joint(up: bool, down: bool, left: bool, right: bool) -> &'static str {
    match (up, down, left, right) {
        (false, true, false, true) => "┌",
        (false, true, true, false) => "┐",
        (true, false, false, true) => "└",
        (true, false, true, false) => "┘",
        (false, true, true, true) => "┬",
        (true, false, true, true) => "┴",
        (true, true, false, true) => "├",
        (true, true, true, false) => "┤",
        (true, true, true, true) => "┼",
        (true, true, false, false) | (true, false, false, false) | (false, true, false, false) => "│",
        _ => "─",
    }
}

pub fn draw(buf: &mut Buffer, area: Rect, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    if area.width < 22 || area.height < 8 {
        return;
    }
    let ws = app.status.week_start();
    let first = NaiveDate::from_ymd_opt(app.cursor.year(), app.cursor.month(), 1).unwrap_or(app.cursor);
    let start = fmt::week_start(first, ws);
    let today = app.today();

    // The weekday names, then six rows of weeks between grid lines.
    let names_y = area.y;
    let xs = edges(area.x, area.width - 1, 7);
    let ys = edges(area.y + 1, area.height - 2, 6);
    for c in 0..7u16 {
        let d = fmt::add_days(start, c as i64);
        let w = xs[c as usize + 1] - xs[c as usize];
        let name = fmt::weekday_short(d.weekday());
        put(buf, xs[c as usize] + 1, names_y, &pad(name, w.saturating_sub(1) as usize), w.saturating_sub(1), theme.dim().add_modifier(Modifier::BOLD));
    }

    let line = theme.line();
    for (ri, &y) in ys.iter().enumerate() {
        for x in xs[0]..=xs[7] {
            let on_col = xs.contains(&x);
            let s = if on_col {
                let ci = xs.iter().position(|&v| v == x).unwrap_or(0);
                joint(ri > 0, ri < 6, ci > 0, ci < 7)
            } else {
                "─"
            };
            set(buf, x, y, s, line);
        }
    }
    for r in 0..6usize {
        for &x in &xs {
            for y in ys[r] + 1..ys[r + 1] {
                set(buf, x, y, "│", line);
            }
        }
    }

    for r in 0..6usize {
        for c in 0..7usize {
            let d = fmt::add_days(start, (r * 7 + c) as i64);
            let cell = Rect::new(xs[c] + 1, ys[r] + 1, xs[c + 1].saturating_sub(xs[c] + 1), ys[r + 1].saturating_sub(ys[r] + 1));
            if cell.width == 0 || cell.height == 0 {
                continue;
            }
            hits.push((cell, Hit::Day(d)));
            draw_cell(buf, cell, app, d, d.month() == app.cursor.month(), d == today, hits);
        }
    }
}

fn draw_cell(buf: &mut Buffer, cell: Rect, app: &App, d: NaiveDate, in_month: bool, is_today: bool, hits: &mut Hits) {
    let theme = app.theme;
    let selected = d == app.cursor;
    if selected {
        fill(buf, cell, Style::default().bg(theme.rgb(0x26, 0x32, 0x48)));
    }
    let base = if selected { Style::default().bg(theme.rgb(0x26, 0x32, 0x48)) } else { Style::default() };
    let num = format!("{:>2}", d.day());
    let num_style = if is_today {
        theme.today()
    } else if !in_month {
        base.fg(theme.rgb(0x66, 0x66, 0x66))
    } else if selected {
        base.add_modifier(Modifier::BOLD)
    } else {
        base
    };
    put(buf, cell.x, cell.y, &num, 2, num_style);
    if d.day() == 1 && cell.width > 8 {
        put(buf, cell.x + 3, cell.y, &fmt::month_name(d.month())[..3], 3, base.fg(theme.rgb(0x99, 0x99, 0x99)));
    }

    let list = app.day_events(d);
    let rows = cell.height.saturating_sub(1) as usize;
    if rows == 0 {
        // Too small for chips: a count beside the number.
        if !list.is_empty() && cell.width > 5 {
            put(buf, cell.x + 3, cell.y, &format!("·{}", list.len()), cell.width - 3, theme.dim());
        }
        return;
    }
    let show = if list.len() > rows { rows - 1 } else { list.len() };
    for (n, &i) in list.iter().take(show).enumerate() {
        let e = &app.events[i];
        let y = cell.y + 1 + n as u16;
        let chosen = selected && n == app.sel;
        let row = Rect::new(cell.x, y, cell.width, 1);
        hits.push((row, Hit::Event(d, n)));
        let text = chip_text(e, d, app.h24());
        if e.all_day || e.first < d || e.last > d {
            // Whole days and days in the middle of a long event: a bar in the calendar's colour.
            let mut style = Style::default().fg(theme.on(e.color)).bg(theme.cal(e.color));
            if chosen {
                style = style.add_modifier(Modifier::BOLD | Modifier::UNDERLINED);
            }
            if e.cancelled() {
                style = style.add_modifier(Modifier::CROSSED_OUT);
            }
            put(buf, row.x, y, &pad(&text, row.width as usize), row.width, style);
        } else {
            let mut style = base;
            if chosen {
                style = theme.selected();
            }
            if e.cancelled() || e.done {
                style = style.add_modifier(Modifier::CROSSED_OUT).fg(theme.rgb(0x88, 0x88, 0x88));
            }
            put(buf, row.x, y, "▌", 1, Style::default().fg(theme.cal(e.color)).bg(if selected { theme.rgb(0x26, 0x32, 0x48) } else { ratatui::style::Color::Reset }));
            put(buf, row.x + 1, y, &pad(&text, row.width.saturating_sub(1) as usize), row.width.saturating_sub(1), style);
        }
    }
    if list.len() > show {
        let y = cell.y + 1 + show as u16;
        put(buf, cell.x, y, &format!("+{} more", list.len() - show), cell.width, theme.dim());
    }
}
