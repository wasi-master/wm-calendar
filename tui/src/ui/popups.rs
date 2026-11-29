//! What opens over the calendar: the keys, the command palette, themes, an event's details and
//! its QR code, quick add, search, the scope prompt, a confirmation, accounts, and the editor.

use chrono::{Datelike, NaiveDate};
use crossterm::event::KeyCode;
use qrcode::{EcLevel, QrCode};
use ratatui::buffer::Buffer;
use ratatui::layout::{Position, Rect, Size};
use ratatui::style::{Color, Modifier, Style};
use ratatui::widgets::{StatefulWidget, Widget};
use tui_qrcode::{Colors, QrCodeWidget, QuietZone};
use tui_scrollview::{ScrollView, ScrollViewState, ScrollbarVisibility};

use crate::app::{Accounts, App, Confirm, Detail, Mode, Palette, Pending, Qr, QuickAdd, ScopePrompt, Search, Themes};
use crate::commands::COMMANDS;
use crate::fmt;
use crate::model;
use crate::ui::icons::{Icon, Icons};
use crate::ui::input::Input;
use crate::ui::kit::{bg_at, bold, centered, fill, keys, pill, pill_width, popup, put, put_mod, row, scrollbar, set, width, wrap, KeyHint};
use crate::ui::theme::{mix, Rgb, Theme};
use crate::ui::{event_title, heading, Hit, Hits};

type Cursor = Option<(u16, u16)>;

/// Which popup is open, as a number: 0 for none. The clock is a page, not a popup.
pub fn kind(m: &Mode) -> u8 {
    match m {
        Mode::Normal | Mode::Clock => 0,
        Mode::Help(_) => 1,
        Mode::Detail(_) => 2,
        Mode::Editor(_) => 3,
        Mode::QuickAdd(_) => 4,
        Mode::Search(_) => 5,
        Mode::Scope(_) => 6,
        Mode::Confirm(_) => 7,
        Mode::Accounts(_) => 8,
        Mode::Palette(_) => 9,
        Mode::Themes(_) => 10,
        Mode::Qr(_) => 11,
    }
}

pub fn open(m: &Mode) -> bool {
    kind(m) > 0
}

/// Draws the open popup. Answers its card, and where the text cursor goes.
pub fn draw(buf: &mut Buffer, area: Rect, app: &App, hits: &mut Hits) -> (Rect, Cursor) {
    match &app.mode {
        Mode::Normal | Mode::Clock => (Rect::default(), None),
        Mode::Help(scroll) => {
            let (r, top) = help(buf, area, app, scroll.get(), hits);
            scroll.set(top);
            (r, None)
        }
        Mode::Detail(d) => (detail(buf, area, app, d, hits), None),
        Mode::Editor(e) => e.draw(buf, area, app, hits),
        Mode::QuickAdd(q) => quick_add(buf, area, app, q, hits),
        Mode::Search(s) => search(buf, area, app, s, hits),
        Mode::Scope(p) => (scope(buf, area, app, p, hits), None),
        Mode::Confirm(c) => (confirm(buf, area, app, c, hits), None),
        Mode::Accounts(a) => (accounts(buf, area, app, a, hits), None),
        Mode::Palette(p) => palette(buf, area, app, p, hits),
        Mode::Themes(t) => (themes(buf, area, app, t, hits), None),
        Mode::Qr(q) => (qr(buf, area, app, q, hits), None),
    }
}

/// The room a popup may take: the screen, less an edge for its shadow.
fn place(w: u16, h: u16, area: Rect) -> Rect {
    centered(w.min(area.width.saturating_sub(2)), h.min(area.height.saturating_sub(1)), area)
}

/// A popup's card, its title at the top, and the rest of the room inside it.
fn titled(buf: &mut Buffer, app: &App, r: Rect, icon: Icon, title: &str, tint: Rgb, hits: &mut Hits) -> Rect {
    hits.push((r, Hit::Card));
    let inner = popup(buf, &app.theme, r, tint);
    bold(buf, inner.x, inner.y, &app.icons.label(icon, title), inner.width, app.theme.strong);
    Rect::new(inner.x, inner.y + 2, inner.width, inner.height.saturating_sub(2))
}

/// The keys along the foot of a popup. Answers the room above them.
fn foot(buf: &mut Buffer, app: &App, inner: Rect, hints: &[KeyHint], hits: &mut Hits) -> Rect {
    if inner.height < 2 {
        return inner;
    }
    keys(buf, &app.theme, &app.icons, Rect::new(inner.x, inner.bottom() - 1, inner.width, 1), hints, hits);
    Rect::new(inner.x, inner.y, inner.width, inner.height.saturating_sub(2))
}

/// A line of text being typed, in a box of its own. Answers where its cursor goes.
pub fn field(buf: &mut Buffer, theme: &Theme, r: Rect, input: &Input, hint: &str, focused: bool) -> Cursor {
    let under = bg_at(buf, r.x, r.y, theme.raised);
    let bg = if focused { mix(under, theme.bg, 0.75) } else { mix(under, theme.bg, 0.25) };
    fill(buf, r, bg);
    let w = r.width.saturating_sub(2);
    let (shown, col) = input.view(w.saturating_sub(1).max(1) as usize);
    if input.text.is_empty() {
        put(buf, r.x + 1, r.y, hint, w, theme.faint);
    } else {
        put(buf, r.x + 1, r.y, &shown, w, theme.text);
    }
    focused.then_some((r.x + 1 + col, r.y))
}

/// The rows of a list that are in sight, so that the chosen one is.
fn window(sel: usize, room: usize, total: usize) -> usize {
    (sel + 1).saturating_sub(room).min(total.saturating_sub(room))
}

// ---- keys ----------------------------------------------------------------------------------

const MOVING: [(&str, &str); 7] = [
    ("← → h l", "a day back or on"),
    ("↑ ↓ k j", "a week, or in some views an event"),
    ("K J", "the day's events"),
    ("PgUp PgDn", "back or on a page (also H L)"),
    ("Tab", "the next view"),
    ("Enter", "open the event, or the day"),
    ("Mouse", "click anything; double-click a day"),
];

const EDITOR: [(&str, &str); 4] = [
    ("Tab", "the next field; Shift-Tab goes back"),
    ("← → Space", "change a choice"),
    ("Ctrl-S", "save (also F2)"),
    ("Esc", "cancel"),
];

enum HelpLine {
    Gap,
    Head(&'static str),
    Key(String, &'static str),
}

/// Answers the card and how far it is scrolled, held to what there is.
fn help(buf: &mut Buffer, area: Rect, app: &App, scroll: u16, hits: &mut Hits) -> (Rect, u16) {
    let theme = app.theme;
    let group = |name: &'static str| {
        let mut out = vec![HelpLine::Head(name)];
        out.extend(COMMANDS.iter().filter(|c| c.group == name && c.key.is_some()).map(|c| HelpLine::Key(c.key.unwrap_or(' ').to_string(), c.name)));
        out.push(HelpLine::Gap);
        out
    };
    let fixed = |name: &'static str, list: &[(&str, &'static str)]| {
        let mut out = vec![HelpLine::Head(name)];
        out.extend(list.iter().map(|(k, what)| HelpLine::Key(k.to_string(), what)));
        out.push(HelpLine::Gap);
        out
    };
    let mut left = fixed("Moving", &MOVING);
    left.extend(group("Events"));
    let mut right = group("Views");
    right.extend(group("Look"));
    right.extend(group("Calendar"));
    let editor = fixed("In the editor", &EDITOR);
    // Two columns where they fit, else one to scroll through.
    let two = area.width >= 112;
    let columns: Vec<Vec<HelpLine>> = if two {
        left.extend(editor);
        vec![left, right]
    } else {
        left.extend(right);
        left.extend(editor);
        vec![left]
    };
    let total = columns.iter().map(Vec::len).max().unwrap_or(0).saturating_sub(1);
    let r = place(if two { 108 } else { 66 }, total as u16 + 7, area);
    let inner = titled(buf, app, r, Icon::Keys, "Keys", theme.accent, hits);
    let body = foot(buf, app, inner, &[("↑ ↓", "scroll", None), ("esc", "close", Some(KeyCode::Esc))], hits);
    let room = body.height as usize;
    let top = (scroll as usize).min(total.saturating_sub(room));
    let w = (body.width - 2) / columns.len() as u16;
    for (c, lines) in columns.iter().enumerate() {
        let x = body.x + c as u16 * (w + 2);
        for (n, line) in lines.iter().skip(top).take(room).enumerate() {
            let y = body.y + n as u16;
            match line {
                HelpLine::Gap => {}
                HelpLine::Head(name) => heading(buf, &theme, x, y, name, w),
                HelpLine::Key(k, what) => {
                    bold(buf, x, y, k, 11, theme.accent);
                    put(buf, x + 11, y, what, w.saturating_sub(11), theme.text);
                }
            }
        }
    }
    scrollbar(buf, &theme, body, top, room, total);
    (r, top as u16)
}

fn palette(buf: &mut Buffer, area: Rect, app: &App, p: &Palette, hits: &mut Hits) -> (Rect, Cursor) {
    let theme = app.theme;
    let r = place(64, 20, area);
    let inner = titled(buf, app, r, Icon::Commands, "Commands", theme.accent, hits);
    let cursor = field(buf, &theme, Rect::new(inner.x, inner.y, inner.width, 1), &p.input, "Type what you want to do", true);
    let list = Rect::new(inner.x, inner.y + 2, inner.width, inner.height.saturating_sub(2));
    let list = foot(buf, app, list, &[("↑ ↓", "choose", None), ("↵", "do it", Some(KeyCode::Enter)), ("esc", "close", Some(KeyCode::Esc))], hits);
    if p.found.is_empty() {
        put(buf, list.x, list.y, "Nothing like that", list.width, theme.muted);
    }
    let room = list.height as usize;
    let top = window(p.sel, room, p.found.len());
    for (n, (i, (at, matched))) in p.found.iter().enumerate().skip(top).take(room).enumerate() {
        let c = &COMMANDS[*at];
        let line = Rect::new(list.x, list.y + n as u16, list.width - 1, 1);
        row(buf, &theme, line, i == p.sel);
        let mut x = line.x + 1;
        if app.icons.nerd {
            put(buf, x, line.y, app.icons.get(c.icon), 2, theme.muted);
            x += 3;
        }
        let key = c.key.map(String::from).unwrap_or_default();
        let room = line.right().saturating_sub(x + 4);
        put(buf, x, line.y, c.name, room, theme.text);
        // The letters that matched. The names are plain letters, one column each.
        for &m in matched {
            if let Some(ch) = c.name.chars().nth(m).filter(|_| (m as u16) < room) {
                bold(buf, x + m as u16, line.y, ch.encode_utf8(&mut [0; 4]), 1, theme.accent);
            }
        }
        bold(buf, line.right().saturating_sub(2), line.y, &key, 1, theme.muted);
        hits.push((line, Hit::Result(i)));
    }
    scrollbar(buf, &theme, list, top, room, p.found.len());
    (r, cursor)
}

fn themes(buf: &mut Buffer, area: Rect, app: &App, t: &Themes, hits: &mut Hits) -> Rect {
    let theme = app.theme;
    let r = place(46, t.list.len() as u16 + 7, area);
    let inner = titled(buf, app, r, Icon::Theme, "Theme", theme.accent, hits);
    let list = foot(buf, app, inner, &[("↑ ↓", "try", None), ("↵", "keep", Some(KeyCode::Enter)), ("esc", "back", Some(KeyCode::Esc))], hits);
    let room = list.height as usize;
    let top = window(t.sel, room, t.list.len());
    for (n, (i, (key, name))) in t.list.iter().enumerate().skip(top).take(room).enumerate() {
        let line = Rect::new(list.x, list.y + n as u16, list.width - 1, 1);
        row(buf, &theme, line, i == t.sel);
        put(buf, line.x + 1, line.y, name, line.width.saturating_sub(14), theme.text);
        // What it looks like, on its own background.
        let swatch = if key == "auto" { theme } else { Theme::named(key, false, theme.truecolor) };
        let x = line.right().saturating_sub(11);
        fill(buf, Rect::new(x, line.y, 10, 1), swatch.bg);
        for (k, c) in [swatch.accent, swatch.green, swatch.orange, swatch.red].into_iter().enumerate() {
            put(buf, x + 1 + k as u16 * 2, line.y, "●", 1, c);
        }
        hits.push((line, Hit::Result(i)));
    }
    scrollbar(buf, &theme, list, top, room, t.list.len());
    r
}

// ---- an event ------------------------------------------------------------------------------

/// A line of an event's details, already cut to its width.
enum Part {
    Blank,
    /// A label, with its icon, and the first line of what it says.
    Said(Icon, &'static str, String, Rgb),
    /// A line under the one before, or of the notes.
    More(String, bool),
    Head(&'static str),
    Pills(Icon, &'static str, Vec<(String, Rgb)>),
}

/// The columns before what a label says.
fn label_width(icons: &Icons) -> u16 {
    if icons.nerd {
        14
    } else {
        11
    }
}

fn details(app: &App, d: &Detail, w: u16) -> Vec<Part> {
    let theme = app.theme;
    let h24 = app.h24();
    let value_w = w.saturating_sub(label_width(&app.icons)) as usize;
    let mut out: Vec<Part> = Vec::new();
    let mut say = |icon: Icon, label: &'static str, text: &str, fg: Rgb| {
        for (n, line) in wrap(text, value_w).into_iter().enumerate() {
            out.push(if n == 0 { Part::Said(icon, label, line, fg) } else { Part::More(line, true) });
        }
    };
    if let Some(i) = &d.item {
        if let Some(z) = i.zone.as_deref().filter(|z| *z != app.status.zone) {
            say(Icon::Zone, "Zone", z, theme.text);
        }
        say(Icon::Where, "Where", &i.location, theme.text);
        if let Some(rule) = &i.rrule {
            say(Icon::Repeat, "Repeats", &fmt::rrule_words(rule), theme.text);
        }
        let words: Vec<String> = i.reminders.iter().map(|&m| fmt::reminder_words(m)).collect();
        say(Icon::Bell, "Reminders", &words.join(", "), theme.text);
        if i.task {
            say(Icon::Done, "Done", if i.done { "yes" } else { "no" }, theme.text);
        }
        if i.status == "CANCELLED" {
            say(Icon::Bad, "Status", "cancelled", theme.red);
        }
        say(Icon::Link, "Link", &i.url, theme.accent);
        if !i.attendees.is_empty() {
            let mut line: Vec<(String, Rgb)> = Vec::new();
            let mut used = 0;
            let mut first = true;
            for a in &i.attendees {
                let who = if a.name.is_empty() { &a.email } else { &a.name };
                let (mark, c) = match a.partstat.as_str() {
                    "ACCEPTED" => (" ✓", theme.green),
                    "DECLINED" => (" ✗", theme.red),
                    "TENTATIVE" => (" ?", theme.orange),
                    _ => ("", theme.muted),
                };
                let text = format!("{who}{}{mark}", if a.organizer { " (organiser)" } else { "" });
                let text = crate::ui::kit::fit(&text, value_w.saturating_sub(2));
                let pw = pill_width(&text) as usize + 1;
                if used + pw > value_w + 1 && !line.is_empty() {
                    out.push(Part::Pills(Icon::People, if first { "People" } else { "" }, std::mem::take(&mut line)));
                    first = false;
                    used = 0;
                }
                used += pw;
                line.push((text, c));
            }
            out.push(Part::Pills(Icon::People, if first { "People" } else { "" }, line));
        }
        if !i.notes.is_empty() {
            if !out.is_empty() {
                out.push(Part::Blank);
            }
            out.push(Part::Head("Notes"));
            out.extend(wrap(&i.notes, w as usize).into_iter().map(|l| Part::More(l, false)));
        }
    }
    if let Some(e) = &d.error {
        out.extend(wrap(e, value_w).into_iter().map(|l| Part::Said(Icon::Bad, "Problem", l, theme.red)));
    }
    if let Some(h) = &d.history {
        let mut past = vec![Part::Head("History")];
        if h.is_empty() {
            past.push(Part::More("No changes recorded".to_string(), false));
        }
        for entry in h {
            let time = |s: &str| model::parse_wall(s).map(|t| format!("{} {}", fmt::day_short(t.date()), fmt::hm(t, h24)));
            let what = match entry.op.to_lowercase().as_str() {
                "insert" => "added",
                "delete" => "deleted",
                _ => "changed",
            };
            let title = entry.after.as_ref().or(entry.before.as_ref()).map(|b| b.title.as_str()).unwrap_or("");
            let by = if entry.actor == "you" { String::new() } else { format!(" by {}", entry.actor) };
            let undone = if entry.undone { " (undone)" } else { "" };
            let start = entry.after.as_ref().and_then(|b| time(&b.start)).map(|t| format!(", {t}")).unwrap_or_default();
            let at = time(&entry.at).unwrap_or_else(|| entry.at.clone());
            let text = format!("{at}  {what}{by}: “{}”{start}{undone}", fmt::title(title));
            past.extend(wrap(&text, w as usize).into_iter().map(|l| Part::More(l, false)));
        }
        // What was asked for comes first.
        past.push(Part::Blank);
        past.append(&mut out);
        out = past;
    }
    out
}

fn detail(buf: &mut Buffer, area: Rect, app: &App, d: &Detail, hits: &mut Hits) -> Rect {
    let theme = app.theme;
    let h24 = app.h24();
    let c = theme.cal(d.item.as_ref().and_then(|i| i.color).unwrap_or(d.inst.color));
    let w = 86.min(area.width.saturating_sub(2));
    // A column is kept for the scroll bar.
    let text_w = w.saturating_sub(if w > 30 { 8 } else { 4 });
    let parts = details(app, d, text_w);
    let title = wrap(&event_title(app, &d.inst), text_w as usize);
    let title_rows = title.len().clamp(1, 2) as u16;
    let r = place(w, parts.len() as u16 + title_rows + 8, area);
    hits.push((r, Hit::Card));
    let inner = popup(buf, &theme, r, c);

    let mut y = inner.y;
    let name = d.item.as_ref().and_then(|i| i.calendar_title.as_deref()).or_else(|| app.calendar(d.inst.calendar).map(|c| c.title.as_str())).unwrap_or(if d.inst.task { "Task" } else { "Event" });
    let name = crate::ui::kit::fit(name, inner.width.saturating_sub(14) as usize);
    let end = pill(buf, &app.icons, inner.x, y, &name, theme.on(c), c);
    if d.inst.read_only {
        put(buf, end + 1, y, &app.icons.label(Icon::Lock, "read only"), inner.right().saturating_sub(end + 1), theme.muted);
    }
    // A blank row under the name, unless the details would lose it.
    y += if inner.height >= parts.len() as u16 + title_rows + 6 || inner.height >= 14 { 2 } else { 1 };
    let m = if crate::ui::struck(&d.inst) { Modifier::CROSSED_OUT } else { Modifier::empty() };
    for (n, line) in title.iter().take(2).enumerate() {
        let line = if n == 1 && title.len() > 2 { format!("{line}…") } else { line.clone() };
        put_mod(buf, inner.x, y, &line, inner.width, theme.strong, m | Modifier::BOLD);
        y += 1;
    }
    let when = match &d.item {
        Some(i) => fmt::when(i.all_day, &i.start, &i.end, h24),
        None => fmt::when(d.inst.all_day, &d.inst.start, &d.inst.end, h24),
    };
    put(buf, inner.x, y, &when, inner.width, theme.ink(c));
    y += 2;

    let key = |k: char| Some(KeyCode::Char(k));
    let mut hints: Vec<KeyHint> = Vec::new();
    if !d.inst.read_only {
        hints.extend([("e", "edit", key('e')), ("d", "delete", key('d'))]);
        hints.push(if d.inst.task { ("x", "tick", key('x')) } else { ("y", "duplicate", key('y')) });
    }
    if !d.inst.task {
        hints.push(("Q", "QR", key('Q')));
    }
    hints.extend([("Y", "copy", key('Y')), ("h", "history", key('h')), ("esc", "close", Some(KeyCode::Esc))]);
    let body = foot(buf, app, Rect::new(inner.x, y, inner.width, inner.bottom().saturating_sub(y)), &hints, hits);
    if body.height == 0 || parts.is_empty() {
        return r;
    }

    // The card is one colour from here down, as the surface the details are on is.
    fill(buf, Rect::new(r.x, body.y, r.width, body.height), theme.raised);

    // The details, on a surface as tall as they are, seen through the room there is.
    let size = Size::new(text_w, parts.len() as u16);
    let mut view = ScrollView::new(size).scrollbars_visibility(ScrollbarVisibility::Never);
    let canvas = view.buf_mut();
    fill(canvas, Rect::new(0, 0, size.width, size.height), theme.raised);
    let lw = label_width(&app.icons);
    for (n, part) in parts.iter().enumerate() {
        let y = n as u16;
        match part {
            Part::Blank => {}
            Part::Head(text) => heading(canvas, &theme, 0, y, text, size.width),
            Part::More(text, under) => {
                let x = if *under { lw } else { 0 };
                put(canvas, x, y, text, size.width.saturating_sub(x), theme.text);
            }
            Part::Said(icon, label, text, fg) => {
                put(canvas, 0, y, &app.icons.label(*icon, label).replace("↻ ", ""), lw - 1, theme.muted);
                put(canvas, lw, y, text, size.width.saturating_sub(lw), *fg);
            }
            Part::Pills(icon, label, pills) => {
                if !label.is_empty() {
                    put(canvas, 0, y, &app.icons.label(*icon, label), lw - 1, theme.muted);
                }
                let mut x = lw;
                for (text, c) in pills {
                    x = pill(canvas, &app.icons, x, y, text, theme.ink(*c), theme.tint(theme.raised, *c, 0.25)) + 1;
                }
            }
        }
    }
    let mut state = ScrollViewState::with_offset(Position::new(0, d.scroll.get().min(size.height.saturating_sub(body.height))));
    view.render(Rect::new(body.x, body.y, text_w.min(body.width), body.height), buf, &mut state);
    d.scroll.set(state.offset().y);
    scrollbar(buf, &theme, body, state.offset().y as usize, body.height as usize, parts.len());
    r
}

fn qr(buf: &mut Buffer, area: Rect, app: &App, q: &Qr, hits: &mut Hits) -> Rect {
    let theme = app.theme;
    let hints: [KeyHint; 1] = [("esc", "back", Some(KeyCode::Esc))];
    let code = QrCode::with_error_correction_level(&q.data, EcLevel::L);
    let widget = code.ok().map(|c| QrCodeWidget::new(c).quiet_zone(QuietZone::Enabled).colors(Colors::Normal).style(Style::default().fg(Color::Rgb(0, 0, 0)).bg(Color::Rgb(255, 255, 255))));
    let size = widget.as_ref().map(|w| w.size(area)).unwrap_or_default();
    // Around the code: the title, when it is, and the keys.
    let (w, h) = ((size.width + 6).max(44), size.height + 8);
    if let Some(widget) = widget.filter(|_| w <= area.width && h <= area.height) {
        let r = centered(w, h, area);
        let inner = titled(buf, app, r, Icon::Qr, fmt::title(&q.title), theme.accent, hits);
        put(buf, inner.x, inner.y - 1, &q.when, inner.width, theme.muted);
        let body = foot(buf, app, inner, &hints, hits);
        widget.render(centered(size.width, size.height, body), buf);
        return r;
    }
    let r = place(56, 10, area);
    let inner = titled(buf, app, r, Icon::Qr, fmt::title(&q.title), theme.accent, hits);
    let body = foot(buf, app, inner, &hints, hits);
    let text = format!("The code needs a window of {w} by {h}. This one is {} by {}.", area.width, area.height);
    for (n, line) in wrap(&text, body.width as usize).iter().take(body.height as usize).enumerate() {
        put(buf, body.x, body.y + n as u16, line, body.width, theme.text);
    }
    r
}

// ---- adding and finding --------------------------------------------------------------------

fn quick_add(buf: &mut Buffer, area: Rect, app: &App, q: &QuickAdd, hits: &mut Hits) -> (Rect, Cursor) {
    let theme = app.theme;
    let h24 = app.h24();
    let r = place(84, 10, area);
    let inner = titled(buf, app, r, Icon::Add, if q.task { "Quick add a task" } else { "Quick add" }, theme.accent, hits);
    let cursor = field(buf, &theme, Rect::new(inner.x, inner.y, inner.width, 1), &q.input, "lunch with Sam tomorrow at 1 for an hour", true);
    let hints: [KeyHint; 2] = [("↵", "save", Some(KeyCode::Enter)), ("esc", "cancel", Some(KeyCode::Esc))];
    let body = foot(buf, app, Rect::new(inner.x, inner.y + 2, inner.width, inner.height.saturating_sub(2)), &hints, hits);
    if body.height == 0 {
        return (r, cursor);
    }
    // The reading, live: each part of it as a pill.
    let mut parts: Vec<(Icon, String, Rgb)> = Vec::new();
    match (&q.error, &q.parsed) {
        (Some(e), _) => {
            put(buf, body.x, body.y, &app.icons.label(Icon::Bad, e), body.width, theme.red);
            return (r, cursor);
        }
        (None, None) => {
            put(buf, body.x, body.y, "Say what, when and where, in your own words.", body.width, theme.muted);
            return (r, cursor);
        }
        (None, Some(p)) => {
            parts.push((Icon::Calendar, fmt::title(&p.title).to_string(), theme.text));
            match (&p.start, &p.end) {
                (Some(s), e) => parts.push((Icon::Clock, fmt::when(p.all_day && e.is_some(), s, e.as_ref().unwrap_or(s), h24), theme.accent)),
                _ if q.task => parts.push((Icon::Clock, "no date".to_string(), theme.muted)),
                _ => parts.push((Icon::Clock, "no time yet".to_string(), theme.orange)),
            }
            if let Some(rule) = &p.rrule {
                parts.push((Icon::Repeat, fmt::rrule_words(rule), theme.green));
            }
            if let Some(l) = &p.location {
                parts.push((Icon::Where, l.clone(), theme.orange));
            }
            if !p.reminders.is_empty() {
                let words: Vec<String> = p.reminders.iter().map(|&m| fmt::reminder_words(m)).collect();
                parts.push((Icon::Bell, format!("{} before", words.join(", ")), theme.muted));
            }
        }
    }
    let (mut x, mut y) = (body.x, body.y);
    for (icon, text, c) in parts {
        let text = crate::ui::kit::fit(&app.icons.label(icon, &text), body.width.saturating_sub(2) as usize);
        if x > body.x && x + pill_width(&text) > body.right() {
            x = body.x;
            y += 1;
        }
        if y >= body.bottom() {
            break;
        }
        let under = bg_at(buf, x, y, theme.raised);
        x = pill(buf, &app.icons, x, y, &text, theme.ink(c), theme.tint(under, c, 0.2)) + 1;
    }
    (r, cursor)
}

fn search(buf: &mut Buffer, area: Rect, app: &App, s: &Search, hits: &mut Hits) -> (Rect, Cursor) {
    let theme = app.theme;
    let r = place(84, 26, area);
    let inner = titled(buf, app, r, Icon::Search, "Search", theme.accent, hits);
    let cursor = field(buf, &theme, Rect::new(inner.x, inner.y, inner.width, 1), &s.input, "Words, a name, or \"dentist last year\"", true);
    let list = Rect::new(inner.x, inner.y + 2, inner.width, inner.height.saturating_sub(2));
    let list = foot(buf, app, list, &[("↑ ↓", "choose", None), ("↵", "open", Some(KeyCode::Enter)), ("esc", "close", Some(KeyCode::Esc))], hits);
    if list.height == 0 {
        return (r, cursor);
    }
    if let Some(e) = &s.error {
        put(buf, list.x, list.y, &app.icons.label(Icon::Bad, e), list.width, theme.red);
        return (r, cursor);
    }
    if s.results.is_empty() {
        let text = if s.input.text.trim().chars().count() < 2 { "Type two letters or more." } else { "Nothing found." };
        put(buf, list.x, list.y, text, list.width, theme.muted);
        return (r, cursor);
    }
    let room = list.height as usize;
    let top = window(s.sel, room, s.results.len());
    let this_year = app.today().year();
    for (n, (i, e)) in s.results.iter().enumerate().skip(top).take(room).enumerate() {
        let line = Rect::new(list.x, list.y + n as u16, list.width - 1, 1);
        let chosen = i == s.sel;
        row(buf, &theme, line, chosen);
        let day = |d: NaiveDate| if d.year() == this_year { fmt::day_short(d) } else { fmt::day_long(d) };
        let when = if e.all_day { day(e.first) } else { format!("{} {}", day(e.first), fmt::hm(e.s, app.h24())) };
        let small = if chosen { theme.text } else { theme.muted };
        put(buf, line.x + 1, line.y, &when, 24, small);
        set(buf, line.x + 26, line.y, "▎", theme.cal(e.color));
        let mut x = line.x + 28;
        x += put_mod(buf, x, line.y, &event_title(app, e), line.right().saturating_sub(x), theme.text, Modifier::BOLD);
        if !e.location.is_empty() && x + 6 < line.right() {
            put(buf, x + 2, line.y, &app.icons.label(Icon::Where, &e.location), line.right() - x - 2, small);
        }
        hits.push((line, Hit::Result(i)));
    }
    scrollbar(buf, &theme, list, top, room, s.results.len());
    (r, cursor)
}

// ---- asking --------------------------------------------------------------------------------

fn scope(buf: &mut Buffer, area: Rect, app: &App, p: &ScopePrompt, hits: &mut Hits) -> Rect {
    let theme = app.theme;
    let (icon, title, tint) = match p.pending {
        Pending::Delete => (Icon::Delete, "Delete a repeating event", theme.red),
        Pending::Edit(_) => (Icon::Edit, "Change a repeating event", theme.accent),
    };
    let r = place(76, 12, area);
    let inner = titled(buf, app, r, icon, title, tint, hits);
    let key = |k: char| Some(KeyCode::Char(k));
    let hints: [KeyHint; 3] = [("↑ ↓", "choose", None), ("↵", "go", Some(KeyCode::Enter)), ("esc", "cancel", Some(KeyCode::Esc))];
    let body = foot(buf, app, inner, &hints, hits);
    put(buf, body.x, body.y, &format!("“{}” repeats. Which ones?", p.title), body.width, theme.text);
    let names = [("t", "This one"), ("f", "This and the ones after it"), ("a", "All of them")];
    for (n, (k, name)) in names.iter().enumerate() {
        let line = Rect::new(body.x, body.y + 2 + n as u16, body.width, 1);
        if line.y >= body.bottom() {
            break;
        }
        row(buf, &theme, line, n == p.sel);
        bold(buf, line.x + 1, line.y, k, 1, theme.accent);
        let used = put_mod(buf, line.x + 4, line.y, name, line.width - 4, theme.text, Modifier::BOLD);
        hits.push((line, Hit::Result(n)));
        hits.push((Rect::new(line.x, line.y, 3, 1), Hit::Key(key(k.chars().next().unwrap_or(' ')).unwrap_or(KeyCode::Null))));
        let Some(Some(pv)) = p.previews.get(n) else { continue };
        let mut about = match pv.affected {
            Some(1) => "1 event".to_string(),
            Some(c) => format!("{c} events"),
            None => "no end".to_string(),
        };
        if pv.overrides_lost > 0 {
            about.push_str(&format!(", {} lose their own changes", pv.overrides_lost));
        }
        if pv.notified > 0 {
            about.push_str(&format!(", {} guest{} told", pv.notified, if pv.notified == 1 { "" } else { "s" }));
        }
        let x = line.x + 4 + used + 2;
        put(buf, x, line.y, &about, line.right().saturating_sub(x), theme.muted);
    }
    r
}

fn confirm(buf: &mut Buffer, area: Rect, app: &App, c: &Confirm, hits: &mut Hits) -> Rect {
    let theme = app.theme;
    let r = place(60, 9, area);
    let inner = titled(buf, app, r, Icon::Delete, &c.text, theme.red, hits);
    let hints: [KeyHint; 2] = [("y", "delete", Some(KeyCode::Char('y'))), ("n", "keep it", Some(KeyCode::Char('n')))];
    let body = foot(buf, app, inner, &hints, hits);
    if body.height > 0 {
        put(buf, body.x, body.y, "You can undo this afterwards with u.", body.width, theme.muted);
    }
    r
}

fn accounts(buf: &mut Buffer, area: Rect, app: &App, a: &Accounts, hits: &mut Hits) -> Rect {
    let theme = app.theme;
    let r = place(84, (a.list.len().max(1) as u16 * 3 + 6).min(area.height), area);
    let inner = titled(buf, app, r, Icon::Accounts, "Accounts", theme.accent, hits);
    let key = |k: char| Some(KeyCode::Char(k));
    let hints: [KeyHint; 3] = [("s", "sync this", key('s')), ("a", "sync all", key('a')), ("esc", "close", Some(KeyCode::Esc))];
    let list = foot(buf, app, inner, &hints, hits);
    if a.list.is_empty() {
        put(buf, list.x, list.y, "No accounts. Add them in the desktop or phone app.", list.width, theme.muted);
        return r;
    }
    // Three rows each, less the blank one after the last.
    let room = ((list.height as usize + 1) / 3).max(1);
    let top = window(a.sel, room, a.list.len());
    for (n, (i, acc)) in a.list.iter().enumerate().skip(top).take(room).enumerate() {
        let y = list.y + n as u16 * 3;
        let block = Rect::new(list.x, y, list.width - 1, 2).intersection(list);
        row(buf, &theme, block, i == a.sel);
        hits.push((block, Hit::Result(i)));
        let kind = match acc.kind.as_str() {
            "LOCAL" => "This computer",
            "CALDAV" => "CalDAV",
            "GOOGLE" => "Google",
            "MSGRAPH" => "Microsoft",
            "ICS_URL" => "Subscription",
            other => other,
        };
        let error = acc.last_error.as_deref().filter(|e| !e.is_empty());
        let mark = if acc.state == "NEEDS_AUTH" || error.is_some() {
            theme.red
        } else if acc.last_success.is_some() || !acc.syncable {
            theme.green
        } else {
            theme.orange
        };
        put(buf, block.x + 1, y, "●", 1, mark);
        let used = bold(buf, block.x + 3, y, &acc.label, block.width.saturating_sub(4 + width(kind) as u16 + 2), theme.text);
        put(buf, block.x + 3 + used + 2, y, kind, block.width.saturating_sub(used + 6), theme.muted);
        if block.height < 2 {
            break;
        }
        let time = |t: &Option<String>| t.as_deref().and_then(model::parse_wall).map(|t| format!("{} {}", fmt::day_short(t.date()), fmt::hm(t, app.h24())));
        let mut info = match time(&acc.last_success) {
            Some(t) => format!("synced {t}"),
            None if acc.syncable => "not synced yet".to_string(),
            None => "does not sync".to_string(),
        };
        if let Some(t) = time(&acc.next_due).filter(|_| acc.syncable) {
            info.push_str(&format!(" · next {t}"));
        }
        let w = block.width.saturating_sub(4);
        let used = put(buf, block.x + 3, y + 1, &info, w, theme.muted);
        let trouble = if acc.state == "NEEDS_AUTH" { Some("sign in again in the desktop app") } else { error };
        if let Some(e) = trouble.filter(|_| used + 4 < w) {
            put(buf, block.x + 3 + used + 2, y + 1, e, w - used - 2, theme.red);
        }
    }
    scrollbar(buf, &theme, list, top, room, a.list.len());
    r
}
