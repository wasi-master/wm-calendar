//! The side panes: tasks, with ticking, and calendars, with showing and hiding.

use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::style::Modifier;

use crate::app::{App, Pane};
use crate::fmt;
use crate::model;
use crate::ui::icons::Icon;
use crate::ui::kit::{bold, fill, put, put_mod, row, scrollbar, width};
use crate::ui::{heading, Hit, Hits};

fn group_name(g: &str) -> &'static str {
    match g {
        "OVERDUE" => "Overdue",
        "TODAY" => "Today",
        "TOMORROW" => "Tomorrow",
        "WEEK" => "This week",
        "LATER" => "Later",
        "SOMEDAY" => "No date",
        "DONE" => "Done",
        _ => "",
    }
}

pub fn draw(buf: &mut Buffer, area: Rect, app: &App, pane: &Pane, hits: &mut Hits) {
    let theme = app.theme;
    fill(buf, area, theme.side);
    if area.width < 12 || area.height < 4 {
        return;
    }
    let gap = u16::from(area.height >= 26);
    let edge = if area.width >= 30 { 2 } else { 1 };
    let r = Rect::new(area.x + edge, area.y + gap, area.width - edge * 2, area.height - gap * 2);
    let (icon, title) = match pane {
        Pane::Tasks { show_done: true, .. } => (Icon::Done, "Tasks, done too"),
        Pane::Tasks { .. } => (Icon::Done, "Tasks"),
        Pane::Calendars { .. } => (Icon::Calendar, "Calendars"),
    };
    bold(buf, r.x, r.y, &app.icons.label(icon, title), r.width, theme.text);
    let list = Rect::new(r.x, r.y + 2, r.width, r.height.saturating_sub(2));
    let room = (list.height as usize).max(1);
    match pane {
        Pane::Tasks { sel, .. } => tasks(buf, list, room, app, *sel, hits),
        Pane::Calendars { sel } => calendars(buf, list, room, app, *sel, hits),
    }
}

enum Line<'a> {
    Gap,
    Group(&'a str),
    Task(usize),
}

fn tasks(buf: &mut Buffer, list: Rect, room: usize, app: &App, sel: usize, hits: &mut Hits) {
    let theme = app.theme;
    if app.tasks.is_empty() {
        put(buf, list.x, list.y, "No open tasks. Press n to add one.", list.width, theme.muted);
        return;
    }
    let mut lines: Vec<Line> = Vec::new();
    let mut group = "";
    for (i, t) in app.tasks.iter().enumerate() {
        if t.group != group || i == 0 {
            group = &t.group;
            if i > 0 {
                lines.push(Line::Gap);
            }
            lines.push(Line::Group(group_name(group)));
        }
        lines.push(Line::Task(i));
    }
    let at = lines.iter().position(|l| matches!(l, Line::Task(i) if *i == sel)).unwrap_or(0);
    let top = (at + 1).saturating_sub(room);
    for (n, line) in lines.iter().skip(top).take(room).enumerate() {
        let y = list.y + n as u16;
        match line {
            Line::Gap => {}
            Line::Group(name) => heading(buf, &theme, list.x, y, name, list.width),
            Line::Task(i) => {
                let t = &app.tasks[*i];
                let r = Rect::new(list.x, y, list.width - 1, 1);
                let chosen = *i == sel;
                row(buf, &theme, r, chosen);
                let color = t.color.or_else(|| app.calendar(t.calendar).map(|c| c.color)).unwrap_or(0xFF1E5BC6);
                put(buf, r.x, y, app.icons.get(if t.done { Icon::Done } else { Icon::Task }), 1, theme.cal(color));
                let due = match t.due.as_deref().and_then(model::parse_wall) {
                    Some(d) if t.all_day => fmt::day_short(d.date()),
                    Some(d) => format!("{} {}", d.format("%-d %b"), fmt::hm(d, app.h24())),
                    None => String::new(),
                };
                let due_w = width(&due) as u16;
                let fg = if chosen {
                    theme.text
                } else if t.group == "OVERDUE" && !t.done {
                    theme.red
                } else {
                    theme.muted
                };
                put(buf, r.right().saturating_sub(due_w), y, &due, due_w, fg);
                let m = if t.done { Modifier::CROSSED_OUT } else { Modifier::empty() };
                let name = if t.priority > 0 && t.priority < 5 { format!("! {}", fmt::title(&t.title)) } else { fmt::title(&t.title).to_string() };
                let name = if t.recurring { format!("{name} {}", app.icons.get(Icon::Repeat)) } else { name };
                put_mod(buf, r.x + 2, y, &name, r.width.saturating_sub(due_w + 3), if t.done { theme.muted } else { theme.text }, m);
                hits.push((r, Hit::Row(*i)));
            }
        }
    }
    scrollbar(buf, &theme, list, top, room, lines.len());
}

fn calendars(buf: &mut Buffer, list: Rect, room: usize, app: &App, sel: usize, hits: &mut Hits) {
    let theme = app.theme;
    let top = (sel + 1).saturating_sub(room);
    for (n, (i, c)) in app.calendars.iter().enumerate().skip(top).take(room).enumerate() {
        let y = list.y + n as u16;
        let r = Rect::new(list.x, y, list.width - 1, 1);
        row(buf, &theme, r, i == sel);
        put(buf, r.x, y, app.icons.get(if c.visible { Icon::Shown } else { Icon::Hidden }), 1, if c.visible { theme.cal(c.color) } else { theme.faint });
        let what = if c.default {
            "default"
        } else if !c.writable {
            "read only"
        } else {
            ""
        };
        let w = what.len() as u16;
        put(buf, r.right().saturating_sub(w), y, what, w, theme.muted);
        put(buf, r.x + 2, y, &c.title, r.width.saturating_sub(w + 3), if c.visible { theme.text } else { theme.muted });
        hits.push((r, Hit::Row(i)));
    }
    scrollbar(buf, &theme, list, top, room, app.calendars.len());
}
