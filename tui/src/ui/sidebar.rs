//! The sidebar: a small month, what is next, the calendars, how full the week is, and tasks.
//! On a short screen the later ones are left out.

use chrono::{Datelike, NaiveDate};
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;

use crate::app::{App, View};
use crate::fmt;
use crate::ui::icons::Icon;
use crate::ui::kit::{bold, fill, put, put_mod, set, Card};
use crate::ui::theme::{mix, Rgb};
use crate::ui::{event_title, heading, now, progress, Hit, Hits};

pub const WIDTH: u16 = 28;
/// The columns inside the sidebar's margins.
const INNER: u16 = WIDTH - 6;

pub fn draw(buf: &mut Buffer, r: Rect, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    fill(buf, r, theme.side);
    let x = r.x + 3;
    let logo = app.icons.get(Icon::Logo);
    bold(buf, x, r.y + 1, logo, 2, theme.accent);
    bold(buf, x + 2, r.y + 1, "WM Calendar", INNER - 2, theme.text);
    let mut y = r.y + 3 + month(buf, x, r.y + 3, app, hits) + 1;

    let calendars = app.calendars.len().min(8) as u16;
    let tasks = app.tasks.iter().filter(|t| !t.done).count().min(4) as u16;
    // Each section with the rows it takes, and the blank one after it.
    type Section = fn(&mut Buffer, u16, u16, &App, &mut Hits);
    let sections: [(u16, Section); 4] = [(5, next), (calendars + 1, calendar_list), (6, week), (tasks + 1, task_list)];
    for (h, section) in sections {
        if h > 1 && y + h <= r.bottom() {
            section(buf, x, y, app, hits);
            y += h + 1;
        }
    }
}

/// The month the cursor is in. Answers its height.
fn month(buf: &mut Buffer, x: u16, y: u16, app: &App, hits: &mut Hits) -> u16 {
    let theme = app.theme;
    let ws = app.status.week_start();
    let first = NaiveDate::from_ymd_opt(app.cursor.year(), app.cursor.month(), 1).unwrap_or(app.cursor);
    let start = fmt::week_start(first, ws);
    let today = app.today();
    for k in 0..7u16 {
        let d = fmt::add_days(start, k as i64);
        put(buf, x + k * 3 + 1, y, &fmt::weekday_short(d.weekday())[..1], 1, theme.faint);
    }
    for w in 0..6u16 {
        let row = y + 1 + w;
        let monday = fmt::add_days(start, w as i64 * 7);
        let shown = app.view == View::Week && fmt::week_start(app.cursor, ws) == monday;
        if shown {
            fill(buf, Rect::new(x - 1, row, 23, 1), theme.raised);
        }
        for k in 0..7u16 {
            let d = fmt::add_days(monday, k as i64);
            let cell = Rect::new(x + k * 3, row, 2, 1);
            let busy = app.events.iter().any(|e| e.touches(d));
            let mut fg = if d.month() != first.month() {
                mix(theme.side, theme.text, 0.28)
            } else if busy {
                theme.text
            } else {
                theme.muted
            };
            if d == today {
                fill(buf, cell, theme.accent);
                fg = theme.on(theme.accent);
            } else if d == app.cursor {
                fill(buf, cell, theme.tint(theme.side, theme.accent, 0.35));
                fg = theme.ink(theme.accent);
            }
            let text = format!("{:>2}", d.day());
            if d == today || d == app.cursor {
                bold(buf, x + k * 3, row, &text, 2, fg);
            } else {
                put(buf, x + k * 3, row, &text, 2, fg);
            }
            hits.push((Rect::new(x + k * 3, row, 3, 1), Hit::Day(d)));
        }
    }
    7
}

/// What is on now, with how far through it is, or else what is next.
fn next(buf: &mut Buffer, x: u16, y: u16, app: &App, _: &mut Hits) {
    let theme = app.theme;
    let now = now();
    let (head, event) = match (app.on_now(now), app.up_next(now)) {
        (Some(e), _) => ("On now", Some(e)),
        (None, e) => ("Up next", e),
    };
    heading(buf, &theme, x, y, &app.icons.label(Icon::Next, head), INNER);
    let Some(e) = event else {
        put(buf, x, y + 1, "Nothing this week", INNER, theme.muted);
        return;
    };
    let on = e.s <= now;
    let mut lines = Vec::new();
    if on {
        lines.push(format!("{} left", fmt::length(((e.e - now).num_seconds() + 59) / 60)));
    } else {
        lines.push(fmt::until(e.s, now, app.h24()));
        lines.push(fmt::span_on(e, e.first, app.h24()));
    }
    if !e.location.is_empty() {
        lines.push(app.icons.label(Icon::Where, &e.location));
    }
    let colors = Card { color: theme.cal(e.color), chosen: false, faded: false, struck: false }.colors(&theme, theme.side);
    let rows = 1 + lines.len() as u16 + u16::from(on);
    fill(buf, Rect::new(x, y + 1, INNER, rows), colors.fill);
    for k in 0..rows {
        set(buf, x, y + 1 + k, "▎", colors.edge);
    }
    let w = INNER - 3;
    bold(buf, x + 2, y + 1, &event_title(app, e), w, colors.head);
    for (k, line) in lines.iter().enumerate() {
        put(buf, x + 2, y + 2 + k as u16, line, w, colors.sub);
    }
    if on {
        let total = (e.e - e.s).num_seconds().max(1) as f32;
        progress(buf, Rect::new(x + 2, y + rows, w, 1), (now - e.s).num_seconds() as f32 / total, colors.edge);
    }
}

fn calendar_list(buf: &mut Buffer, x: u16, y: u16, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    heading(buf, &theme, x, y, &app.icons.label(Icon::Calendar, "Calendars"), INNER);
    for (i, c) in app.calendars.iter().take(8).enumerate() {
        let row = y + 1 + i as u16;
        let colour = theme.cal(c.color);
        put(buf, x, row, if c.visible { "●" } else { "○" }, 1, if c.visible { colour } else { theme.faint });
        put(buf, x + 2, row, &c.title, INNER - 5, if c.visible { theme.text } else { theme.faint });
        if !c.writable {
            put(buf, x + INNER - 2, row, app.icons.get(Icon::Lock), 2, theme.faint);
        }
        hits.push((Rect::new(x, row, INNER, 1), Hit::Calendar(i)));
    }
}

/// How many hours of each day of the cursor's week are taken.
fn week(buf: &mut Buffer, x: u16, y: u16, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    let start = fmt::week_start(app.cursor, app.status.week_start());
    let today = app.today();
    let days: Vec<(NaiveDate, i64)> = (0..7).map(|k| fmt::add_days(start, k)).map(|d| (d, app.busy_minutes(d))).collect();
    let total: i64 = days.iter().map(|(_, m)| m).sum();
    heading(buf, &theme, x, y, &app.icons.label(Icon::Busy, "Busy"), INNER);
    let sum = fmt::length(total);
    put(buf, x + INNER - (sum.chars().count() as u16).min(INNER), y, &sum, INNER, theme.faint);
    // At least a working day to the top, so a quiet week looks quiet.
    let most = days.iter().map(|(_, m)| *m).max().unwrap_or(0).max(8 * 60);
    let height = 4u16;
    let (low, high): (Rgb, Rgb) = (mix(theme.side, theme.accent, 0.55), mix(theme.accent, theme.strong, 0.25));
    for (k, (d, minutes)) in days.iter().enumerate() {
        let cx = x + k as u16 * 3;
        let eighths = (minutes * height as i64 * 8 / most) as u16;
        for level in 0..height {
            let n = eighths.saturating_sub(level * 8).min(8) as usize;
            let c = mix(low, high, level as f32 / (height - 1) as f32);
            let c = if *d < today { mix(c, theme.side, 0.45) } else { c };
            put(buf, cx, y + height - level, &["", "▁", "▂", "▃", "▄", "▅", "▆", "▇", "█"][n].repeat(2), 2, c);
        }
        let letter = &fmt::weekday_short(d.weekday())[..1];
        if *d == today {
            bold(buf, cx, y + height + 1, letter, 1, theme.accent);
        } else {
            put(buf, cx, y + height + 1, letter, 1, theme.faint);
        }
        hits.push((Rect::new(cx, y + 1, 3, height + 1), Hit::Day(*d)));
    }
}

fn task_list(buf: &mut Buffer, x: u16, y: u16, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    let open: Vec<_> = app.tasks.iter().filter(|t| !t.done).collect();
    heading(buf, &theme, x, y, &app.icons.label(Icon::Done, "Tasks"), INNER);
    let count = open.len().to_string();
    put(buf, x + INNER - count.len() as u16, y, &count, INNER, theme.faint);
    for (i, t) in open.iter().take(4).enumerate() {
        let row = y + 1 + i as u16;
        put(buf, x, row, app.icons.get(Icon::Task), 1, if t.group == "OVERDUE" { theme.red } else { theme.muted });
        put_mod(buf, x + 2, row, fmt::title(&t.title), INNER - 2, theme.text, Default::default());
    }
    hits.push((Rect::new(x, y, INNER, 1 + open.len().min(4) as u16), Hit::Tasks));
}
