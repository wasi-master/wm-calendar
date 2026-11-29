//! The month: six weeks, each day with its events. Events over several days are bars across
//! them; the rest are a line each, under the bars or in the gaps between.

use chrono::{Datelike, NaiveDate};
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;

use crate::app::App;
use crate::fmt;
use crate::ui::kit::{bg_at, bold, edges, fill, pill, put, put_mod, set, Card};
use crate::ui::theme::{color, mix};
use crate::ui::{event_title, faded, now, spans, struck, width, Hit, Hits};

pub fn draw(buf: &mut Buffer, area: Rect, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    if area.width < 22 || area.height < 7 {
        return;
    }
    let first = NaiveDate::from_ymd_opt(app.cursor.year(), app.cursor.month(), 1).unwrap_or(app.cursor);
    let start = fmt::week_start(first, app.status.week_start());
    let today = app.today();
    let xs = edges(area.x, area.width, 7);
    let ys = edges(area.y + 1, area.height - 1, 6);
    for c in 0..7usize {
        let name = fmt::weekday_short(fmt::add_days(start, c as i64).weekday());
        let here = fmt::week_start(today, app.status.week_start()) == fmt::week_start(app.cursor, app.status.week_start()) && fmt::add_days(start, c as i64).weekday() == today.weekday();
        bold(buf, xs[c] + 1, area.y, name, (xs[c + 1] - xs[c]).saturating_sub(1), if here { theme.accent } else { theme.faint });
    }
    for w in 0..6usize {
        let monday = fmt::add_days(start, w as i64 * 7);
        let row = Rect::new(area.x, ys[w], area.width, ys[w + 1] - ys[w]);
        if row.height > 0 {
            week(buf, row, &xs, monday, first.month(), app, hits);
        }
    }
}

/// One day's column of a week.
struct Day {
    date: NaiveDate,
    cell: Rect,
    in_month: bool,
    /// Every event of the day, as places in `app.events`, in the order they are chosen in.
    list: Vec<usize>,
}

fn week(buf: &mut Buffer, r: Rect, xs: &[u16], start: NaiveDate, month: u32, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    let (today, now) = (app.today(), now());
    let days: Vec<Day> = (0..7)
        .map(|c| {
            let date = fmt::add_days(start, c as i64);
            // A column between the days, but not when they are very narrow.
            let w = xs[c + 1] - xs[c];
            let cell = Rect::new(xs[c], r.y, if w > 6 { w - 1 } else { w }, r.height);
            Day { date, cell, in_month: date.month() == month, list: app.day_events(date) }
        })
        .collect();

    for day in &days {
        let (d, cell) = (day.date, day.cell);
        hits.push((cell, Hit::Day(d)));
        if d == app.cursor {
            fill(buf, cell, theme.tint(theme.bg, theme.accent, 0.16));
        } else if d == today {
            fill(buf, cell, mix(theme.bg, theme.accent, 0.06));
        } else if d.weekday().num_days_from_monday() >= 5 {
            fill(buf, cell, mix(theme.bg, theme.side, 0.7));
        }
    }
    // A thin line over the week.
    for x in r.left()..r.right() {
        let under = bg_at(buf, x, r.y, theme.bg);
        set(buf, x, r.y, "▔", theme.line(under));
    }
    for day in &days {
        let (d, cell) = (day.date, day.cell);
        let num = d.day().to_string();
        let label = if d.day() == 1 && cell.width > 8 { format!("{num} {}", &fmt::month_name(d.month())[..3]) } else { num };
        if d == today && cell.width as usize > width(&label) + 1 {
            pill(buf, &app.icons, cell.x, cell.y, &label, theme.on(theme.accent), theme.accent);
        } else {
            let fg = if d == today {
                theme.accent
            } else if day.in_month {
                theme.text
            } else {
                theme.faint
            };
            let x = cell.x + u16::from(cell.width > 3);
            if day.in_month || d == today {
                bold(buf, x, cell.y, &label, cell.right() - x, fg);
            } else {
                put(buf, x, cell.y, &label, cell.right() - x, fg);
            }
        }
    }

    let rows = r.height as usize - 1;
    if rows == 0 {
        // No room for titles: a dot for each event.
        for day in &days {
            let x = day.cell.x + 4;
            for (n, &i) in day.list.iter().take(day.cell.width.saturating_sub(4) as usize).enumerate() {
                set(buf, x + n as u16, day.cell.y, "•", theme.cal(app.events[i].color));
            }
        }
        return;
    }

    let bars = spans::row(app, start, 7);
    let on_day = |c: usize| bars.iter().filter(move |s| s.from <= c && c <= s.to);
    let timed = |day: &Day| -> Vec<usize> { day.list.iter().copied().filter(|&i| !spans::is_bar(&app.events[i])).collect() };
    let fits = |c: usize| on_day(c).all(|s| s.lane < rows) && on_day(c).count() + timed(&days[c]).len() <= rows;
    // Where a day has too much, the week's last row is left for "+2 more", so no bar is cut
    // off partway along.
    let bar_rows = if (0..7).all(fits) { rows } else { rows - 1 };
    let top = r.y + 1;

    for s in bars.iter().filter(|s| s.lane < bar_rows) {
        let e = &app.events[s.event];
        let y = top + s.lane as u16;
        let x0 = days[s.from].cell.x;
        let x1 = days[s.to].cell.right();
        let here = s.from..=s.to;
        let chosen = here.clone().any(|c| days[c].date == app.cursor && days[c].list.get(app.sel) == Some(&s.event));
        let outside = here.clone().all(|c| !days[c].in_month);
        let card = Card { color: theme.cal(e.color), chosen, faded: outside || faded(e, now), struck: struck(e) };
        let colors = card.colors(&theme, theme.bg);
        let (left, right) = if chosen || card.faded { (colors.fill, colors.fill) } else { theme.bar(card.color) };
        let w = x1 - x0;
        for k in 0..w {
            fill(buf, Rect::new(x0 + k, y, 1, 1), mix(left, right, k as f32 / w.max(1) as f32));
        }
        set(buf, x0, y, if s.before { "◂" } else { "▎" }, colors.edge);
        if s.after && w > 3 {
            set(buf, x1 - 1, y, "▸", colors.edge);
        }
        put_mod(buf, x0 + 1, y, &event_title(app, e), w.saturating_sub(if s.after { 2 } else { 1 }), colors.head, card.modifier() | ratatui::style::Modifier::BOLD);
        for c in here {
            if let Some(n) = days[c].list.iter().position(|&i| i == s.event) {
                let cell = days[c].cell;
                hits.push((Rect::new(cell.x, y, cell.width, 1), Hit::Event(days[c].date, n)));
            }
        }
    }

    for (c, day) in days.iter().enumerate() {
        let hidden = on_day(c).filter(|s| s.lane >= bar_rows).count();
        let timed = timed(day);
        let mut free: Vec<usize> = (0..rows).filter(|&row| !on_day(c).any(|s| s.lane < bar_rows && s.lane == row)).collect();
        if hidden > 0 || timed.len() > free.len() {
            free.retain(|&row| row < rows - 1);
        }
        for (&row, &i) in free.iter().zip(&timed) {
            let n = day.list.iter().position(|&k| k == i).unwrap_or(0);
            let line = Rect::new(day.cell.x, top + row as u16, day.cell.width, 1);
            hits.push((line, Hit::Event(day.date, n)));
            chip(buf, line, app, i, day, n == app.sel && day.date == app.cursor);
        }
        let left = hidden + timed.len().saturating_sub(free.len());
        if left > 0 {
            let all = left == day.list.len();
            let room = day.cell.width.saturating_sub(1);
            let long = if all { format!("{left} event{}", if left == 1 { "" } else { "s" }) } else { format!("+{left} more") };
            let text = if width(&long) <= room as usize { long } else { format!("+{left}") };
            put(buf, day.cell.x + 1, top + rows as u16 - 1, &text, room, theme.muted);
        }
    }
}

/// A timed event as one line of its day.
fn chip(buf: &mut Buffer, r: Rect, app: &App, i: usize, day: &Day, chosen: bool) {
    let theme = app.theme;
    let e = &app.events[i];
    let under = bg_at(buf, r.x, r.y, theme.bg);
    let dull = !day.in_month || faded(e, now());
    let card = Card { color: theme.cal(e.color), chosen, faded: dull, struck: struck(e) };
    let colors = card.colors(&theme, under);
    let (edge, time, title) = if chosen {
        fill(buf, r, colors.fill);
        (colors.edge, colors.sub, colors.head)
    } else if dull {
        (mix(under, card.color, 0.6), theme.faint, mix(under, theme.text, 0.6))
    } else {
        (card.color, theme.muted, theme.text)
    };
    if r.width > 4 {
        set(buf, r.x, r.y, "▎", edge);
    }
    let mut x = r.x + 1;
    // The time too, when the title still fits or there is plenty of room.
    let (at, name) = (fmt::hm(e.s, app.h24()), event_title(app, e));
    if r.width >= 22 || width(&at) + 1 + width(&name) < r.width as usize {
        x += put(buf, x, r.y, &at, 8, time) + 1;
    }
    let m = if chosen { ratatui::style::Modifier::BOLD } else { Default::default() };
    put_mod(buf, x, r.y, &name, r.right().saturating_sub(x), title, card.modifier() | m);
    if chosen {
        // Over the glyph's cell too, so the whole line reads as one.
        if let Some(c) = buf.cell_mut((r.x, r.y)) {
            c.set_bg(color(colors.fill));
        }
    }
}
