//! The agenda: the coming days as a list, each day's events under its name.

use chrono::NaiveDate;
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};

use crate::app::App;
use crate::fmt;
use crate::ui::{fill, pad, put, Hit, Hits};

enum Row {
    Day(NaiveDate),
    Event(usize, NaiveDate, usize),
    Nothing,
}

pub fn draw(buf: &mut Buffer, area: Rect, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    let h24 = app.h24();
    let today = app.today();
    let list = app.agenda_list();

    // The rows: a heading for each day that has something (and for today), then its events.
    let mut rows: Vec<Row> = Vec::new();
    let mut last: Option<NaiveDate> = None;
    for (k, (d, i)) in list.iter().enumerate() {
        if last != Some(*d) {
            if last.is_some() {
                rows.push(Row::Nothing);
            }
            rows.push(Row::Day(*d));
            last = Some(*d);
        }
        rows.push(Row::Event(k, *d, *i));
    }
    if rows.is_empty() {
        put(buf, area.x + 2, area.y + 1, "Nothing in the next 60 days. Press n or a to add an event.", area.width.saturating_sub(4), theme.dim());
        return;
    }

    // Scrolled so the selected event is in sight.
    let height = area.height as usize;
    let sel_row = rows.iter().position(|r| matches!(r, Row::Event(k, _, _) if *k == app.sel)).unwrap_or(0);
    let mut top = app.agenda_top.get();
    if sel_row < top + 1 {
        top = sel_row.saturating_sub(1);
    }
    if sel_row >= top + height {
        top = sel_row + 1 - height;
    }
    app.agenda_top.set(top);

    let time_w: u16 = if h24 { 13 } else { 17 };
    for (n, row) in rows.iter().skip(top).take(height).enumerate() {
        let y = area.y + n as u16;
        match row {
            Row::Nothing => {}
            Row::Day(d) => {
                let mut label = fmt::day_long(*d);
                if *d == today {
                    label.push_str("  · today");
                } else if *d == fmt::add_days(today, 1) {
                    label.push_str("  · tomorrow");
                }
                let style = if *d == today { Style::default().fg(theme.accent()).add_modifier(Modifier::BOLD) } else { Style::default().add_modifier(Modifier::BOLD) };
                put(buf, area.x + 1, y, &label, area.width.saturating_sub(2), style);
            }
            Row::Event(k, d, i) => {
                let e = &app.events[*i];
                let r = Rect::new(area.x, y, area.width, 1);
                let chosen = *k == app.sel;
                let base = if chosen { theme.selected() } else { Style::default() };
                if chosen {
                    fill(buf, r, base);
                }
                let mut x = area.x + 3;
                put(buf, x, y, &pad(&fmt::span_on(e, *d, h24), time_w as usize), time_w, if chosen { base } else { theme.dim() });
                x += time_w + 1;
                put(buf, x, y, "▌", 1, Style::default().fg(theme.cal(e.color)));
                x += 2;
                let mut text = String::new();
                if e.task {
                    text.push_str(if e.done { "☑ " } else { "☐ " });
                }
                text.push_str(if e.title.is_empty() { "(no title)" } else { e.title.as_str() });
                if !e.location.is_empty() {
                    text.push_str(&format!("  · {}", e.location));
                }
                if e.recurring {
                    text.push_str("  ↻");
                }
                let mut style = base;
                if e.cancelled() || e.done {
                    style = style.add_modifier(Modifier::CROSSED_OUT);
                }
                let cal = app.calendar(e.calendar).map(|c| c.title.clone()).unwrap_or_default();
                let cal_w = (cal.chars().count() as u16).min(24);
                let room = (area.x + area.width).saturating_sub(x + cal_w + 2);
                put(buf, x, y, &text, room, style);
                if cal_w > 0 && area.width > 60 {
                    put(buf, area.x + area.width - cal_w - 1, y, &cal, cal_w, if chosen { base } else { theme.dim() });
                }
                hits.push((r, Hit::AgendaRow(*k)));
            }
        }
    }
}
