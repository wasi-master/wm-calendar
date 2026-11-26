//! The side panes: tasks, with ticking, and calendars, with showing and hiding.

use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};
use ratatui::widgets::{Block, BorderType, Borders, Clear};
use ratatui::Frame;

use crate::app::{App, Pane};
use crate::fmt;
use crate::model;
use crate::ui::{fill, pad, put, Hit, Hits};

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

pub fn draw(f: &mut Frame, area: Rect, app: &App, pane: &Pane, hits: &mut Hits) {
    let theme = app.theme;
    f.render_widget(Clear, area);
    let title = match pane {
        Pane::Tasks { show_done: true, .. } => " Tasks, done too ",
        Pane::Tasks { .. } => " Tasks ",
        Pane::Calendars { .. } => " Calendars ",
    };
    let block = Block::default().borders(Borders::ALL).border_type(BorderType::Rounded).title(title).border_style(Style::default().fg(theme.accent()));
    let inner = block.inner(area);
    f.render_widget(block, area);
    let buf = f.buffer_mut();
    if inner.height < 2 || inner.width < 6 {
        return;
    }
    let list_h = inner.height - 1;
    let foot_y = inner.y + inner.height - 1;

    match pane {
        Pane::Tasks { sel, .. } => {
            // Rows: a heading where the group changes, then the task.
            let mut rows: Vec<(Option<usize>, String)> = Vec::new();
            let mut group = String::new();
            for (i, t) in app.tasks.iter().enumerate() {
                if t.group != group {
                    group = t.group.clone();
                    rows.push((None, group_name(&group).to_string()));
                }
                rows.push((Some(i), String::new()));
            }
            if rows.is_empty() {
                put(buf, inner.x + 1, inner.y, "No open tasks", inner.width - 2, theme.dim());
            }
            let sel_row = rows.iter().position(|(i, _)| *i == Some(*sel)).unwrap_or(0);
            let top = if sel_row >= list_h as usize { sel_row + 1 - list_h as usize } else { 0 };
            for (n, (idx, heading)) in rows.iter().skip(top).take(list_h as usize).enumerate() {
                let y = inner.y + n as u16;
                match idx {
                    None => put(buf, inner.x + 1, y, heading, inner.width - 2, theme.dim().add_modifier(Modifier::BOLD)),
                    Some(i) => {
                        let t = &app.tasks[*i];
                        let r = Rect::new(inner.x, y, inner.width, 1);
                        let chosen = *i == *sel;
                        let style = if chosen { theme.selected() } else { Style::default() };
                        if chosen {
                            fill(buf, r, style);
                        }
                        let color = t.color.or_else(|| app.calendar(t.calendar).map(|c| c.color)).unwrap_or(0xFF1E5BC6);
                        put(buf, inner.x, y, "▌", 1, Style::default().fg(theme.cal(color)));
                        let due = match t.due.as_deref().and_then(model::parse_wall) {
                            Some(d) if t.all_day => fmt::day_short(d.date()),
                            Some(d) => format!("{} {}", d.format("%-d %b"), fmt::hm(d, app.h24())),
                            None => String::new(),
                        };
                        let due_w = due.chars().count() as u16;
                        let mark = if t.done { "☑ " } else { "☐ " };
                        let text_w = inner.width.saturating_sub(due_w + 3);
                        let mut ts = style;
                        if t.done {
                            ts = ts.add_modifier(Modifier::CROSSED_OUT);
                        }
                        let title = if t.title.is_empty() { "(no title)" } else { t.title.as_str() };
                        put(buf, inner.x + 1, y, &pad(&format!("{mark}{title}"), text_w as usize), text_w, ts);
                        if due_w > 0 {
                            let overdue = t.group == "OVERDUE";
                            let ds = if chosen { style } else if overdue { theme.error() } else { theme.dim() };
                            put(buf, (inner.x + inner.width).saturating_sub(due_w + 1), y, &due, due_w, ds);
                        }
                        hits.push((r, Hit::Row(*i)));
                    }
                }
            }
            put(buf, inner.x + 1, foot_y, "space tick · n new · D done · Esc", inner.width - 2, theme.dim());
        }
        Pane::Calendars { sel } => {
            let top = if *sel >= list_h as usize { *sel + 1 - list_h as usize } else { 0 };
            for (n, (i, c)) in app.calendars.iter().enumerate().skip(top).take(list_h as usize).enumerate() {
                let y = inner.y + n as u16;
                let r = Rect::new(inner.x, y, inner.width, 1);
                let chosen = i == *sel;
                let style = if chosen { theme.selected() } else { Style::default() };
                if chosen {
                    fill(buf, r, style);
                }
                put(buf, inner.x + 1, y, if c.visible { "[x]" } else { "[ ]" }, 3, style);
                put(buf, inner.x + 5, y, "●", 1, Style::default().fg(theme.cal(c.color)));
                let mut label = c.title.clone();
                if !c.writable {
                    label.push_str(" (read only)");
                }
                if c.default {
                    label.push_str(" *");
                }
                let ls = if c.visible { style } else { style.fg(theme.rgb(0x88, 0x88, 0x88)) };
                put(buf, inner.x + 7, y, &label, inner.width.saturating_sub(8), ls);
                hits.push((r, Hit::Row(i)));
            }
            put(buf, inner.x + 1, foot_y, "space show/hide · Esc", inner.width - 2, theme.dim());
        }
    }
}
