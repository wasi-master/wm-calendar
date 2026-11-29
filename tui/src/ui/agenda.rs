//! The agenda: the coming days as a list, each day's date beside its events.

use chrono::{Datelike, NaiveDate};
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::style::Modifier;

use crate::app::App;
use crate::fmt;
use crate::ui::icons::Icon;
use crate::ui::kit::{bold, pill, put, put_mod, row, scrollbar, set, width};
use crate::ui::theme::mix;
use crate::ui::{event_title, faded, now, struck, Hit, Hits};

enum Row {
    Event(usize, NaiveDate, usize),
    Nothing,
}

pub fn draw(buf: &mut Buffer, area: Rect, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    let h24 = app.h24();
    let (today, now) = (app.today(), now());
    let list = app.agenda_list();
    if list.is_empty() {
        bold(buf, area.x, area.y, "Nothing in the next 60 days", area.width, theme.text);
        put(buf, area.x, area.y + 1, "Press a to add something.", area.width, theme.muted);
        return;
    }

    let mut rows: Vec<Row> = Vec::new();
    let mut last: Option<NaiveDate> = None;
    for (k, (d, i)) in list.iter().enumerate() {
        if last.is_some_and(|l| l != *d) {
            rows.push(Row::Nothing);
        }
        last = Some(*d);
        rows.push(Row::Event(k, *d, *i));
    }

    // Scrolled so the chosen event is in sight.
    let height = (area.height as usize).max(1);
    let sel_row = rows.iter().position(|r| matches!(r, Row::Event(k, _, _) if *k == app.sel)).unwrap_or(0);
    let mut top = app.agenda_top.get().min(rows.len().saturating_sub(height));
    if sel_row < top + 1 {
        top = sel_row.saturating_sub(1);
    }
    if sel_row >= top + height {
        top = sel_row + 1 - height;
    }
    app.agenda_top.set(top);

    // The date's column; on a narrow screen, the weekday goes.
    let wide = area.width >= 72;
    let date_w: u16 = if wide { 21 } else { 8 };
    let time_w: u16 = if h24 { 11 } else { 15 };
    let mut dated: Option<NaiveDate> = None;
    for (n, r) in rows.iter().skip(top).take(height).enumerate() {
        let y = area.y + n as u16;
        let Row::Event(k, d, i) = r else { continue };
        if dated != Some(*d) {
            // The first row of a day in sight has its date, wherever the list is scrolled to.
            dated = Some(*d);
            let mut x = area.x;
            if wide {
                bold(buf, x, y, fmt::weekday_short(d.weekday()), 3, if *d == today { theme.accent } else { theme.muted });
                x += 4;
            }
            let label = format!("{} {}", d.day(), &fmt::month_name(d.month())[..3]);
            if *d == today {
                pill(buf, &app.icons, x, y, &label, theme.on(theme.accent), theme.accent);
            } else {
                bold(buf, x + 1, y, &label, 6, theme.text);
            }
            let near = match (*d - today).num_days() {
                0 => "today",
                1 => "tmrw",
                _ => "",
            };
            if wide {
                put(buf, area.x + 13, y, near, 6, if *d == today { theme.accent } else { theme.muted });
            }
        }
        let e = &app.events[*i];
        let r = Rect::new(area.x + date_w, y, area.width.saturating_sub(date_w + 2), 1);
        let chosen = *k == app.sel;
        let dull = faded(e, now);
        row(buf, &theme, r, chosen);
        hits.push((r, Hit::AgendaRow(*k)));
        let c = theme.cal(e.color);
        set(buf, r.x, y, "▎", if dull && !chosen { mix(theme.bg, c, 0.6) } else { c });
        let mut x = r.x + 2;
        let small = if chosen { theme.text } else { theme.muted };
        put(buf, x, y, &fmt::span_on(e, *d, h24), time_w.min(r.right().saturating_sub(x)), small);
        x += time_w + 1;
        if x >= r.right() {
            continue;
        }
        // The calendar's name on the right, where it leaves room for the title.
        let name = app.calendar(e.calendar).map(|c| c.title.as_str()).unwrap_or("");
        let name_w = (width(name) as u16).min(20);
        let mut end = r.right();
        if r.width >= 70 && name_w > 0 {
            end -= name_w + 1;
            put(buf, end, y, name, name_w, small);
            end -= 2;
        }
        let mut m = if struck(e) { Modifier::CROSSED_OUT } else { Modifier::empty() };
        if !dull || chosen {
            m |= Modifier::BOLD;
        }
        x += put_mod(buf, x, y, &event_title(app, e), end.saturating_sub(x), if dull && !chosen { theme.faint } else { theme.text }, m);
        if e.recurring && x + 3 < end {
            x += 1 + put(buf, x + 1, y, app.icons.get(Icon::Repeat), 2, small);
        }
        if !e.location.is_empty() && x + 6 < end {
            put(buf, x + 2, y, &app.icons.label(Icon::Where, &e.location), end - x - 2, if dull && !chosen { theme.faint } else { small });
        }
    }
    scrollbar(buf, &theme, area, top, height, rows.len());
}
