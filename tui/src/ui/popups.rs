//! What opens over the calendar: help, an event's details, quick add, search, the scope
//! prompt, a confirmation, accounts, and the editor.

use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, BorderType, Borders, Clear, Paragraph, Wrap};
use ratatui::Frame;

use crate::app::{Accounts, App, Confirm, Detail, Mode, Pending, QuickAdd, ScopePrompt, Search};
use crate::fmt;
use crate::model;
use crate::ui::{centered, fill, pad, put, Hit, Hits, Theme};

fn frame(f: &mut Frame, r: Rect, title: &str, theme: &Theme) -> Rect {
    f.render_widget(Clear, r);
    let block = Block::default()
        .borders(Borders::ALL)
        .border_type(BorderType::Rounded)
        .title(title.to_string())
        .border_style(Style::default().fg(theme.accent()));
    let inner = block.inner(r);
    f.render_widget(block, r);
    inner
}

pub fn draw(f: &mut Frame, area: Rect, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    match &app.mode {
        Mode::Normal => {}
        Mode::Help => help(f, area, &theme),
        Mode::Detail(d) => detail(f, area, app, d),
        Mode::Editor(e) => e.draw(f, area, &theme),
        Mode::QuickAdd(q) => quick_add(f, area, app, q),
        Mode::Search(s) => search(f, area, app, s, hits),
        Mode::Scope(p) => scope(f, area, &theme, p),
        Mode::Confirm(c) => confirm(f, area, &theme, c),
        Mode::Accounts(a) => accounts(f, area, app, a),
    }
}

const KEYS: [(&str, &str); 30] = [
    ("h j k l, arrows", "move a day, a week (month, year) or an event (week, day, agenda)"),
    ("J / K", "next / previous event of the day"),
    ("H / L, PgUp / PgDn", "previous / next month, week, day or year"),
    ("Tab / Shift-Tab", "next / previous view"),
    ("1 2 3 4 5", "month, week, day, agenda, year"),
    ("t", "today"),
    ("Enter", "open the event (or the day)"),
    ("n", "new event"),
    ("a", "quick add: type a sentence, Enter saves"),
    ("e", "edit the event"),
    ("d", "delete the event"),
    ("y", "duplicate the event"),
    ("x", "tick a task off, or open it again"),
    ("u", "undo the last change"),
    ("/", "search"),
    ("T", "tasks pane (space ticks, n adds, D shows done)"),
    ("c", "calendars pane (space shows or hides)"),
    ("s", "sync every account now"),
    ("S", "accounts and their syncs"),
    ("r", "read the calendar again from disk"),
    ("?", "this help"),
    ("q, Ctrl-C", "quit"),
    ("", ""),
    ("In the editor", ""),
    ("Tab, ↓ / Shift-Tab, ↑", "next / previous field"),
    ("← →, space", "change a choice"),
    ("Ctrl-S, F2", "save"),
    ("Esc", "cancel"),
    ("", ""),
    ("Mouse", "click a day or an event, double-click a day to open it, scroll to move"),
];

fn help(f: &mut Frame, area: Rect, theme: &Theme) {
    let r = centered(84, KEYS.len() as u16 + 3, area);
    let inner = frame(f, r, " Keys ", theme);
    let buf = f.buffer_mut();
    for (n, (k, what)) in KEYS.iter().enumerate() {
        let y = inner.y + n as u16;
        if y >= inner.y + inner.height {
            break;
        }
        let ks = if what.is_empty() { Style::default().add_modifier(Modifier::BOLD) } else { Style::default().fg(theme.accent()).add_modifier(Modifier::BOLD) };
        put(buf, inner.x + 1, y, k, 24, ks);
        put(buf, inner.x + 26, y, what, inner.width.saturating_sub(27), Style::default());
    }
    put(buf, inner.x + 1, inner.y + inner.height.saturating_sub(1), "Any key closes this", inner.width.saturating_sub(2), theme.dim());
}

/// "Thu 3 Dec 2026, 10:00–11:00", from an item's start and end as the core gives them.
pub fn when_text(all_day: bool, start: &str, end: &str, h24: bool) -> String {
    let (Some(s), Some(e)) = (model::parse_wall(start), model::parse_wall(end)) else {
        return start.to_string();
    };
    if all_day {
        let last = fmt::add_days(e.date(), -1).max(s.date());
        return if last == s.date() { format!("{}, all day", fmt::day_long(s.date())) } else { format!("{} to {}", fmt::day_long(s.date()), fmt::day_long(last)) };
    }
    if s.date() == e.date() {
        format!("{}, {}–{}", fmt::day_long(s.date()), fmt::hm(s, h24), fmt::hm(e, h24))
    } else {
        format!("{} {} to {} {}", fmt::day_long(s.date()), fmt::hm(s, h24), fmt::day_long(e.date()), fmt::hm(e, h24))
    }
}

fn detail(f: &mut Frame, area: Rect, app: &App, d: &Detail) {
    let theme = app.theme;
    let h24 = app.h24();
    let r = centered(76, 22, area);
    let inner = frame(f, r, if d.inst.task { " Task " } else { " Event " }, &theme);
    let mut lines: Vec<Line> = Vec::new();
    let label = |s: &str| Span::styled(format!("{s:<11}"), theme.dim());
    let color = d.item.as_ref().and_then(|i| i.color).unwrap_or(d.inst.color);
    let title = if d.inst.title.is_empty() { "(no title)".to_string() } else { d.inst.title.clone() };
    lines.push(Line::from(vec![
        Span::styled("▌ ", Style::default().fg(theme.cal(color))),
        Span::styled(title, Style::default().add_modifier(Modifier::BOLD)),
    ]));
    lines.push(Line::from(""));
    match &d.item {
        Some(i) => {
            lines.push(Line::from(vec![label("When"), Span::raw(when_text(i.all_day, &i.start, &i.end, h24))]));
            if let Some(z) = &i.zone {
                if z != &app.status.zone {
                    lines.push(Line::from(vec![label("Zone"), Span::raw(z.clone())]));
                }
            }
            if let Some(c) = &i.calendar_title {
                let ro = if i.read_only { " (read only)" } else { "" };
                lines.push(Line::from(vec![label("Calendar"), Span::raw(format!("{c}{ro}"))]));
            }
            if !i.location.is_empty() {
                lines.push(Line::from(vec![label("Where"), Span::raw(i.location.clone())]));
            }
            if let Some(rule) = &i.rrule {
                lines.push(Line::from(vec![label("Repeats"), Span::raw(fmt::rrule_words(rule))]));
            }
            if !i.reminders.is_empty() {
                let words: Vec<String> = i.reminders.iter().map(|&m| fmt::reminder_words(m)).collect();
                lines.push(Line::from(vec![label("Reminders"), Span::raw(words.join(", "))]));
            }
            if i.task {
                lines.push(Line::from(vec![label("Done"), Span::raw(if i.done { "yes" } else { "no" })]));
            }
            if i.status == "CANCELLED" {
                lines.push(Line::from(vec![label("Status"), Span::styled("cancelled", theme.error())]));
            }
            if !i.attendees.is_empty() {
                let people: Vec<String> = i
                    .attendees
                    .iter()
                    .take(6)
                    .map(|a| {
                        let who = if a.name.is_empty() { a.email.clone() } else { a.name.clone() };
                        let how = match a.partstat.as_str() {
                            "ACCEPTED" => " ✓",
                            "DECLINED" => " ✗",
                            "TENTATIVE" => " ?",
                            _ => "",
                        };
                        format!("{who}{how}{}", if a.organizer { " (organiser)" } else { "" })
                    })
                    .collect();
                let more = if i.attendees.len() > 6 { format!(", and {} more", i.attendees.len() - 6) } else { String::new() };
                lines.push(Line::from(vec![label("People"), Span::raw(people.join(", ") + &more)]));
            }
            if !i.url.is_empty() {
                lines.push(Line::from(vec![label("Link"), Span::raw(i.url.clone())]));
            }
            if !i.notes.is_empty() {
                lines.push(Line::from(""));
                for l in i.notes.lines().take(8) {
                    lines.push(Line::from(l.to_string()));
                }
            }
        }
        None => {
            lines.push(Line::from(vec![label("When"), Span::raw(when_text(d.inst.all_day, &d.inst.start, &d.inst.end, h24))]));
        }
    }
    if let Some(e) = &d.error {
        lines.push(Line::from(""));
        lines.push(Line::from(Span::styled(e.clone(), theme.error())));
    }
    if let Some(h) = &d.history {
        lines.push(Line::from(""));
        lines.push(Line::from(Span::styled("History", Style::default().add_modifier(Modifier::BOLD))));
        if h.is_empty() {
            lines.push(Line::from(Span::styled("No changes recorded", theme.dim())));
        }
        for entry in h.iter().take(10) {
            let at = model::parse_wall(&entry.at).map(|t| format!("{} {}", fmt::day_short(t.date()), fmt::hm(t, h24))).unwrap_or_else(|| entry.at.clone());
            let what = match entry.op.as_str() {
                "insert" => "added",
                "delete" => "deleted",
                _ => "changed",
            };
            let title = entry.after.as_ref().or(entry.before.as_ref()).map(|b| b.title.clone()).unwrap_or_default();
            let by = if entry.actor == "you" { String::new() } else { format!(" by {}", entry.actor) };
            let undone = if entry.undone { " (undone)" } else { "" };
            let start = entry.after.as_ref().map(|b| b.start.clone()).unwrap_or_default();
            let start = model::parse_wall(&start).map(|t| format!(", {} {}", fmt::day_short(t.date()), fmt::hm(t, h24))).unwrap_or_default();
            lines.push(Line::from(vec![
                Span::styled(format!("{at:<16}"), theme.dim()),
                Span::raw(format!("{what}{by}: “{title}”{start}{undone}")),
            ]));
        }
    }
    let body = Rect::new(inner.x + 1, inner.y, inner.width.saturating_sub(2), inner.height.saturating_sub(1));
    f.render_widget(Paragraph::new(lines).wrap(Wrap { trim: false }), body);
    let keys = if d.inst.read_only { "h history · Esc close (read only)" } else if d.inst.task { "e edit · x done · d delete · y duplicate · h history · Esc" } else { "e edit · d delete · y duplicate · h history · Esc close" };
    put(f.buffer_mut(), inner.x + 1, inner.y + inner.height.saturating_sub(1), keys, inner.width.saturating_sub(2), theme.dim());
}

fn quick_add(f: &mut Frame, area: Rect, app: &App, q: &QuickAdd) {
    let theme = app.theme;
    let h24 = app.h24();
    let w = area.width.saturating_sub(8).min(90);
    let r = Rect::new(area.x + (area.width - w) / 2, area.y + area.height.saturating_sub(7), w, 5);
    let inner = frame(f, r, if q.task { " Quick add a task " } else { " Quick add " }, &theme);
    let (shown, col) = q.input.view(inner.width.saturating_sub(4) as usize);
    let buf = f.buffer_mut();
    put(buf, inner.x + 1, inner.y, "›", 1, Style::default().fg(theme.accent()).add_modifier(Modifier::BOLD));
    put(buf, inner.x + 3, inner.y, &shown, inner.width.saturating_sub(4), Style::default());
    if q.input.text.is_empty() {
        put(buf, inner.x + 3, inner.y, "lunch with Sam tomorrow at 1 for an hour", inner.width.saturating_sub(4), theme.dim());
    }
    // The reading, live.
    let reading = match (&q.error, &q.parsed) {
        (Some(e), _) => Line::from(Span::styled(e.clone(), theme.error())),
        (None, Some(p)) => {
            let mut parts: Vec<Span> = Vec::new();
            let title = if p.title.is_empty() { "(no title)".to_string() } else { p.title.clone() };
            parts.push(Span::styled(title, Style::default().add_modifier(Modifier::BOLD)));
            match (&p.start, &p.end) {
                (Some(s), Some(e)) => parts.push(Span::raw(format!(" · {}", when_text(p.all_day, s, e, h24)))),
                (Some(s), None) => parts.push(Span::raw(format!(" · {s}"))),
                _ if q.task => parts.push(Span::styled(" · no date", theme.dim())),
                _ => parts.push(Span::styled(" · no time yet", theme.error())),
            }
            if let Some(rule) = &p.rrule {
                parts.push(Span::raw(format!(" · {}", fmt::rrule_words(rule))));
            }
            if let Some(l) = &p.location {
                parts.push(Span::raw(format!(" · at {l}")));
            }
            if !p.reminders.is_empty() {
                let words: Vec<String> = p.reminders.iter().map(|&m| fmt::reminder_words(m)).collect();
                parts.push(Span::raw(format!(" · remind {}", words.join(", "))));
            }
            Line::from(parts)
        }
        (None, None) => Line::from(Span::styled("Type a sentence; Enter saves it, Esc cancels", theme.dim())),
    };
    f.render_widget(Paragraph::new(reading), Rect::new(inner.x + 1, inner.y + 2, inner.width.saturating_sub(2), 1));
    f.set_cursor_position((inner.x + 3 + col, inner.y));
}

fn search(f: &mut Frame, area: Rect, app: &App, s: &Search, hits: &mut Hits) {
    let theme = app.theme;
    let h24 = app.h24();
    let r = centered(84, area.height.saturating_sub(4).min(26), area);
    let inner = frame(f, r, " Search ", &theme);
    let (shown, col) = s.input.view(inner.width.saturating_sub(4) as usize);
    let buf = f.buffer_mut();
    put(buf, inner.x + 1, inner.y, "/", 1, Style::default().fg(theme.accent()).add_modifier(Modifier::BOLD));
    put(buf, inner.x + 3, inner.y, &shown, inner.width.saturating_sub(4), Style::default());
    let list_y = inner.y + 2;
    let room = inner.height.saturating_sub(3) as usize;
    if let Some(e) = &s.error {
        put(buf, inner.x + 1, list_y, e, inner.width.saturating_sub(2), theme.error());
    } else if s.results.is_empty() {
        let text = if s.input.text.trim().chars().count() < 2 { "Type two letters or more: words, a name, \"dentist last year\"" } else { "Nothing found" };
        put(buf, inner.x + 1, list_y, text, inner.width.saturating_sub(2), theme.dim());
    }
    let top = if s.sel >= room { s.sel + 1 - room } else { 0 };
    for (n, (i, e)) in s.results.iter().enumerate().skip(top).take(room).enumerate() {
        let y = list_y + n as u16;
        let row = Rect::new(inner.x, y, inner.width, 1);
        let chosen = i == s.sel;
        let style = if chosen { theme.selected() } else { Style::default() };
        if chosen {
            fill(buf, row, style);
        }
        let when = if e.all_day { fmt::day_short(e.first) } else { format!("{} {}", fmt::day_short(e.first), fmt::hm(e.s, h24)) };
        put(buf, inner.x + 1, y, &pad(&when, 18), 18, if chosen { style } else { theme.dim() });
        put(buf, inner.x + 20, y, "▌", 1, Style::default().fg(theme.cal(e.color)));
        let mut text = if e.title.is_empty() { "(no title)".to_string() } else { e.title.clone() };
        if !e.location.is_empty() {
            text.push_str(&format!("  · {}", e.location));
        }
        put(buf, inner.x + 22, y, &text, inner.width.saturating_sub(23), style);
        hits.push((row, Hit::Result(i)));
    }
    put(buf, inner.x + 1, inner.y + inner.height.saturating_sub(1), "↑ ↓ choose · Enter open · Esc close", inner.width.saturating_sub(2), theme.dim());
    f.set_cursor_position((inner.x + 3 + col, inner.y));
}

fn scope(f: &mut Frame, area: Rect, theme: &Theme, p: &ScopePrompt) {
    let r = centered(60, 9, area);
    let heading = match p.pending {
        Pending::Delete => " Delete a repeating event ",
        Pending::Edit(_) => " Change a repeating event ",
    };
    let inner = frame(f, r, heading, theme);
    let buf = f.buffer_mut();
    put(buf, inner.x + 1, inner.y, &format!("“{}” repeats. Which ones?", p.title), inner.width.saturating_sub(2), Style::default().add_modifier(Modifier::BOLD));
    let names = ["t  This event", "f  This and the ones after it", "a  All of them"];
    for (n, name) in names.iter().enumerate() {
        let y = inner.y + 2 + n as u16;
        let chosen = n == p.sel;
        let style = if chosen { theme.selected() } else { Style::default() };
        let mut text = name.to_string();
        if let Some(Some(pv)) = p.previews.get(n) {
            let count = match pv.affected {
                Some(1) => " (1 occurrence".to_string(),
                Some(c) => format!(" ({c} occurrences"),
                None => " (every one, no end".to_string(),
            };
            text.push_str(&count);
            if pv.overrides_lost > 0 {
                text.push_str(&format!(", {} changed ones lose their changes", pv.overrides_lost));
            }
            if pv.notified > 0 {
                text.push_str(&format!(", {} guests told", pv.notified));
            }
            text.push(')');
        }
        put(buf, inner.x + 1, y, &pad(&text, inner.width.saturating_sub(2) as usize), inner.width.saturating_sub(2), style);
    }
    put(buf, inner.x + 1, inner.y + inner.height.saturating_sub(1), "t f a, or ↑ ↓ and Enter · Esc cancel", inner.width.saturating_sub(2), theme.dim());
}

fn confirm(f: &mut Frame, area: Rect, theme: &Theme, c: &Confirm) {
    let r = centered(56, 5, area);
    let inner = frame(f, r, " Delete ", theme);
    let buf = f.buffer_mut();
    put(buf, inner.x + 1, inner.y, &c.text, inner.width.saturating_sub(2), Style::default().add_modifier(Modifier::BOLD));
    put(buf, inner.x + 1, inner.y + 2, "y delete · n keep (u undoes a delete)", inner.width.saturating_sub(2), theme.dim());
}

fn accounts(f: &mut Frame, area: Rect, app: &App, a: &Accounts) {
    let theme = app.theme;
    let r = centered(90, (a.list.len() as u16 * 2 + 5).clamp(7, area.height), area);
    let inner = frame(f, r, " Accounts ", &theme);
    let buf = f.buffer_mut();
    if a.list.is_empty() {
        put(buf, inner.x + 1, inner.y, "No accounts. Add them in the desktop or phone app.", inner.width.saturating_sub(2), theme.dim());
    }
    for (n, acc) in a.list.iter().enumerate() {
        let y = inner.y + (n as u16) * 2;
        if y + 1 >= inner.y + inner.height.saturating_sub(1) {
            break;
        }
        let chosen = n == a.sel;
        let style = if chosen { theme.selected() } else { Style::default() };
        let kind = match acc.kind.as_str() {
            "LOCAL" => "this computer",
            "CALDAV" => "CalDAV",
            "GOOGLE" => "Google",
            "MSGRAPH" => "Microsoft",
            "ICS_URL" => "subscription",
            other => other,
        };
        put(buf, inner.x + 1, y, &pad(&format!("{}  ({kind})", acc.label), inner.width.saturating_sub(2) as usize), inner.width.saturating_sub(2), style.add_modifier(Modifier::BOLD));
        let mut info = String::new();
        if let Some(t) = acc.last_success.as_deref().and_then(model::parse_wall) {
            info.push_str(&format!("synced {} {}", fmt::day_short(t.date()), fmt::hm(t, app.h24())));
        } else if acc.syncable {
            info.push_str("not synced yet");
        } else {
            info.push_str("does not sync");
        }
        if let Some(t) = acc.next_due.as_deref().and_then(model::parse_wall) {
            if acc.syncable {
                info.push_str(&format!(" · next {} {}", fmt::day_short(t.date()), fmt::hm(t, app.h24())));
            }
        }
        if acc.state == "NEEDS_AUTH" {
            info.push_str(" · sign in again in the desktop app");
        }
        let err = acc.last_error.clone().filter(|e| !e.is_empty());
        put(buf, inner.x + 3, y + 1, &info, inner.width.saturating_sub(4), theme.dim());
        if let Some(e) = err {
            let x = inner.x + 3 + (info.chars().count() as u16).min(inner.width) + 3;
            put(buf, x, y + 1, &e, (inner.x + inner.width).saturating_sub(x + 1), theme.error());
        }
    }
    put(buf, inner.x + 1, inner.y + inner.height.saturating_sub(1), "Enter / s sync this · a sync all · Esc close", inner.width.saturating_sub(2), theme.dim());
}
