//! The event editor: a form for a new event or task, or for changing one. What it builds is
//! the core's draft (for `save`) or its fields (for `edit`).

use std::cell::RefCell;

use chrono::{Datelike, NaiveDate, NaiveDateTime};
use crossterm::event::{KeyCode, KeyEvent, KeyModifiers};
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};
use ratatui::widgets::Widget;
use ratatui_textarea::{CursorMove, TextArea, WrapMode};
use serde_json::{json, Value};

use crate::app::App;

use crate::fmt;
use crate::model::{self, ItemDetail};
use crate::ui::icons::Icon;
use crate::ui::input::Input;
use crate::ui::kit::{bg_at, bold, centered, fill, keys, pill, pill_width, popup, put, KeyHint};
use crate::ui::popups::field;
use crate::ui::theme::{color, mix};
use crate::ui::{Hit, Hits};

pub struct CalChoice {
    pub id: i64,
    pub title: String,
    pub color: i64,
}

pub enum EditorAction {
    None,
    Cancel,
    Save,
}

/// What saving the form asks of the core.
pub enum Save {
    New { draft: Value, title: String },
    Edit { master: i64, occurrence: String, recurring: bool, fields: Value, title: String },
}

enum Kind {
    New,
    Edit { master: i64, occurrence: String, recurring: bool },
}

#[derive(Clone, Copy, PartialEq)]
enum Field {
    Title,
    AllDay,
    StartDate,
    StartTime,
    EndDate,
    EndTime,
    Location,
    Notes,
    Calendar,
    Repeat,
    Reminders,
    SaveButton,
}

const FIELDS: [Field; 12] = [
    Field::Title,
    Field::AllDay,
    Field::StartDate,
    Field::StartTime,
    Field::EndDate,
    Field::EndTime,
    Field::Location,
    Field::Notes,
    Field::Calendar,
    Field::Repeat,
    Field::Reminders,
    Field::SaveButton,
];

/// The repeats offered; a rule that is none of them shows as "Custom" and is kept as it is.
const REPEATS: [&str; 7] = ["Does not repeat", "Every day", "Every weekday", "Every week", "Every 2 weeks", "Every month", "Every year"];
const CUSTOM: usize = REPEATS.len();

pub struct Editor {
    kind: Kind,
    task: bool,
    title: Input,
    all_day: bool,
    start_date: Input,
    start_time: Input,
    end_date: Input,
    end_time: Input,
    location: Input,
    /// Its scrolling moves as it is drawn.
    notes: RefCell<TextArea<'static>>,
    calendars: Vec<CalChoice>,
    calendar: usize,
    repeat: usize,
    custom_rule: Option<String>,
    reminders: Input,
    focus: usize,
    pub error: Option<String>,
    /// As the form opened, so an edit sends only what changed in the repeat and the calendar.
    first_repeat: usize,
    first_calendar: usize,
    first_notes: String,
    today: NaiveDate,
}

fn date_text(d: NaiveDate) -> String {
    fmt::day_long(d)
}

fn time_text(t: NaiveDateTime, h24: bool) -> String {
    fmt::hm(t, h24)
}

fn notes_area(text: &str) -> TextArea<'static> {
    let mut area = TextArea::new(text.lines().map(str::to_string).collect());
    area.set_wrap_mode(WrapMode::WordOrGlyph);
    area.set_cursor_line_style(Style::default());
    area.set_placeholder_text("");
    area.move_cursor(CursorMove::Bottom);
    area.move_cursor(CursorMove::End);
    area
}

/// "9", "09:30", "930", "9:30pm", "21.30": an hour and minute.
pub fn parse_time(s: &str) -> Option<(u32, u32)> {
    let t = s.trim().to_lowercase().replace(' ', "");
    let (t, pm) = if let Some(x) = t.strip_suffix("am") {
        (x.to_string(), Some(false))
    } else if let Some(x) = t.strip_suffix("pm") {
        (x.to_string(), Some(true))
    } else {
        (t.clone(), None)
    };
    let (h, m) = if let Some((h, m)) = t.split_once(|c: char| c == ':' || c == '.') {
        (h.parse::<u32>().ok()?, m.parse::<u32>().ok()?)
    } else if t.len() >= 3 && t.chars().all(|c| c.is_ascii_digit()) {
        let (h, m) = t.split_at(t.len() - 2);
        (h.parse::<u32>().ok()?, m.parse::<u32>().ok()?)
    } else {
        (t.parse::<u32>().ok()?, 0)
    };
    let h = match pm {
        // On a 12-hour clock: 12am is midnight, 12pm noon.
        Some(pm) => {
            if h == 0 || h > 12 {
                return None;
            }
            h % 12 + if pm { 12 } else { 0 }
        }
        None => h,
    };
    (h < 24 && m < 60).then_some((h, m))
}

/// "10, 1h, 1d": minutes before, each a number with m, h or d after it (minutes when bare).
pub fn parse_reminders(s: &str) -> Result<Vec<i64>, String> {
    let mut out = Vec::new();
    for part in s.split(|c: char| c == ',' || c == ' ').map(str::trim).filter(|p| !p.is_empty()) {
        let p = part.to_lowercase();
        let (num, unit) = match p.char_indices().find(|(_, c)| !c.is_ascii_digit()) {
            Some((i, _)) => (&p[..i], &p[i..]),
            None => (p.as_str(), ""),
        };
        let n: i64 = num.parse().map_err(|_| format!("Not a reminder: {part}"))?;
        let m = match unit {
            "" | "m" | "min" | "mins" => n,
            "h" | "hr" | "hour" | "hours" => n * 60,
            "d" | "day" | "days" => n * 1440,
            "w" | "week" | "weeks" => n * 10080,
            _ => return Err(format!("Not a reminder: {part} (use 10, 30m, 1h or 1d)")),
        };
        if !out.contains(&m) {
            out.push(m);
        }
    }
    Ok(out)
}

fn reminders_text(list: &[i64]) -> String {
    list.iter()
        .map(|&m| {
            if m > 0 && m % 1440 == 0 {
                format!("{}d", m / 1440)
            } else if m > 0 && m % 60 == 0 {
                format!("{}h", m / 60)
            } else {
                m.to_string()
            }
        })
        .collect::<Vec<_>>()
        .join(", ")
}

/// The rule for repeat choice `i` of an event starting on `d`.
fn rule_for(i: usize, d: NaiveDate) -> Option<String> {
    let day = fmt::weekday_code(d.weekday());
    match i {
        1 => Some("FREQ=DAILY".to_string()),
        2 => Some("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR".to_string()),
        3 => Some(format!("FREQ=WEEKLY;BYDAY={day}")),
        4 => Some(format!("FREQ=WEEKLY;INTERVAL=2;BYDAY={day}")),
        5 => Some(format!("FREQ=MONTHLY;BYMONTHDAY={}", d.day())),
        6 => Some("FREQ=YEARLY".to_string()),
        _ => None,
    }
}

/// Which repeat choice `rule` is, for an event starting on `d`; [`CUSTOM`] for any other rule.
fn choice_of(rule: Option<&str>, d: NaiveDate) -> usize {
    let Some(rule) = rule else { return 0 };
    let r = rule.trim().trim_start_matches("RRULE:");
    let day = fmt::weekday_code(d.weekday());
    if r == "FREQ=DAILY" {
        1
    } else if r == "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR" {
        2
    } else if r == "FREQ=WEEKLY" || r == format!("FREQ=WEEKLY;BYDAY={day}") {
        3
    } else if r == "FREQ=WEEKLY;INTERVAL=2" || r == format!("FREQ=WEEKLY;INTERVAL=2;BYDAY={day}") {
        4
    } else if r == "FREQ=MONTHLY" || r == format!("FREQ=MONTHLY;BYMONTHDAY={}", d.day()) {
        5
    } else if r == "FREQ=YEARLY" {
        6
    } else {
        CUSTOM
    }
}

fn notes_text(area: &TextArea) -> String {
    area.lines().join("\n")
}

impl Editor {
    #[allow(clippy::too_many_arguments)]
    pub fn new_event(day: NaiveDate, hour: u32, length_min: i64, calendars: Vec<CalChoice>, default: Option<i64>, task: bool, today: NaiveDate, h24: bool) -> Editor {
        let start = day.and_hms_opt(hour.min(23), 0, 0).unwrap_or_default();
        let end = start + chrono::Duration::minutes(length_min.max(5));
        let calendar = default.and_then(|id| calendars.iter().position(|c| c.id == id)).unwrap_or(0);
        Editor {
            kind: Kind::New,
            task,
            title: Input::default(),
            all_day: task,
            start_date: Input::new(&date_text(start.date())),
            start_time: Input::new(&time_text(start, h24)),
            end_date: Input::new(&date_text(end.date())),
            end_time: Input::new(&time_text(end, h24)),
            location: Input::default(),
            notes: RefCell::new(notes_area("")),
            calendars,
            calendar,
            repeat: 0,
            custom_rule: None,
            reminders: Input::default(),
            focus: 0,
            error: None,
            first_repeat: 0,
            first_calendar: calendar,
            first_notes: String::new(),
            today,
        }
    }

    pub fn edit(d: &ItemDetail, calendars: Vec<CalChoice>, today: NaiveDate, h24: bool) -> Editor {
        let start = model::parse_wall(&d.start).unwrap_or_default();
        let end = model::parse_wall(&d.end).unwrap_or(start);
        // A whole day's end is the next midnight; the form shows the last day itself.
        let end_shown = if d.all_day { fmt::add_days(end.date(), -1).max(start.date()).and_hms_opt(0, 0, 0).unwrap_or(end) } else { end };
        let calendar = calendars.iter().position(|c| c.id == d.calendar).unwrap_or(0);
        let repeat = choice_of(d.rrule.as_deref(), start.date());
        Editor {
            kind: Kind::Edit { master: d.master, occurrence: d.occurrence.clone(), recurring: d.recurring },
            task: d.task,
            title: Input::new(&d.title),
            all_day: d.all_day,
            start_date: Input::new(&date_text(start.date())),
            start_time: Input::new(&time_text(start, h24)),
            end_date: Input::new(&date_text(end_shown.date())),
            end_time: Input::new(&time_text(end_shown, h24)),
            location: Input::new(&d.location),
            notes: RefCell::new(notes_area(&d.notes)),
            calendars,
            calendar,
            repeat,
            custom_rule: if repeat == CUSTOM { d.rrule.clone() } else { None },
            reminders: Input::new(&reminders_text(&d.reminders)),
            focus: 0,
            error: None,
            first_repeat: repeat,
            first_calendar: calendar,
            first_notes: notes_text(&notes_area(&d.notes)),
            today,
        }
    }

    fn field(&self) -> Field {
        FIELDS[self.focus.min(FIELDS.len() - 1)]
    }

    fn skipped(&self, f: Field) -> bool {
        self.all_day && matches!(f, Field::StartTime | Field::EndTime)
    }

    fn step(&mut self, by: i32) {
        let n = FIELDS.len() as i32;
        let mut i = self.focus as i32;
        loop {
            i = (i + by).rem_euclid(n);
            if !self.skipped(FIELDS[i as usize]) {
                break;
            }
        }
        self.focus = i as usize;
    }

    fn repeat_count(&self) -> usize {
        if self.custom_rule.is_some() {
            CUSTOM + 1
        } else {
            CUSTOM
        }
    }

    fn input(&mut self) -> Option<&mut Input> {
        match self.field() {
            Field::Title => Some(&mut self.title),
            Field::StartDate => Some(&mut self.start_date),
            Field::StartTime => Some(&mut self.start_time),
            Field::EndDate => Some(&mut self.end_date),
            Field::EndTime => Some(&mut self.end_time),
            Field::Location => Some(&mut self.location),
            Field::Reminders => Some(&mut self.reminders),
            _ => None,
        }
    }

    pub fn paste(&mut self, s: &str) {
        if self.field() == Field::Notes {
            // Terminals send a pasted line break as a carriage return.
            self.notes.get_mut().insert_str(s.replace("\r\n", "\n").replace('\r', "\n"));
            return;
        }
        if let Some(i) = self.input() {
            i.insert_str(s);
        }
    }

    pub fn key(&mut self, k: KeyEvent) -> EditorAction {
        let ctrl = k.modifiers.contains(KeyModifiers::CONTROL);
        match k.code {
            KeyCode::Esc => return EditorAction::Cancel,
            KeyCode::Char('s') if ctrl => return EditorAction::Save,
            KeyCode::F(2) => return EditorAction::Save,
            KeyCode::Tab | KeyCode::BackTab => {}
            _ if self.field() == Field::Notes => {
                // Up and down move within the notes, and leave them past their ends.
                let notes = self.notes.get_mut();
                let at = |n: &TextArea| (n.cursor().0, n.cursor().1);
                let before = at(notes);
                notes.input(k);
                let still = at(notes) == before;
                match k.code {
                    KeyCode::Up if still => self.step(-1),
                    KeyCode::Down if still => self.step(1),
                    _ => {}
                }
                return EditorAction::None;
            }
            _ => {}
        }
        match k.code {
            KeyCode::Tab | KeyCode::Down => {
                self.step(1);
                return EditorAction::None;
            }
            KeyCode::BackTab | KeyCode::Up => {
                self.step(-1);
                return EditorAction::None;
            }
            KeyCode::Enter => {
                if self.field() == Field::SaveButton {
                    return EditorAction::Save;
                }
                self.step(1);
                return EditorAction::None;
            }
            _ => {}
        }
        match self.field() {
            Field::AllDay => {
                if matches!(k.code, KeyCode::Char(' ') | KeyCode::Left | KeyCode::Right) {
                    self.all_day = !self.all_day;
                }
            }
            Field::Calendar => {
                let n = self.calendars.len().max(1);
                match k.code {
                    KeyCode::Left => self.calendar = (self.calendar + n - 1) % n,
                    KeyCode::Right | KeyCode::Char(' ') => self.calendar = (self.calendar + 1) % n,
                    _ => {}
                }
            }
            Field::Repeat => {
                let n = self.repeat_count();
                match k.code {
                    KeyCode::Left => self.repeat = (self.repeat + n - 1) % n,
                    KeyCode::Right | KeyCode::Char(' ') => self.repeat = (self.repeat + 1) % n,
                    _ => {}
                }
            }
            Field::SaveButton => {
                if k.code == KeyCode::Char(' ') {
                    return EditorAction::Save;
                }
            }
            _ => {
                if let Some(i) = self.input() {
                    i.key(k);
                }
            }
        }
        EditorAction::None
    }

    /// The form read into the core's terms, or what is wrong with it.
    pub fn build(&self) -> Result<Save, String> {
        let sd = fmt::parse_date(&self.start_date.text, self.today).ok_or("The start date can't be read. Try 3 Dec, friday or 2026-12-03")?;
        let ed = fmt::parse_date(&self.end_date.text, self.today).ok_or("The end date can't be read. Try 3 Dec, friday or 2026-12-03")?;
        let (start, end) = if self.all_day {
            if ed < sd {
                return Err("The event ends before it starts".to_string());
            }
            // The core's whole-day end is the midnight after the last day.
            (sd.and_hms_opt(0, 0, 0).unwrap_or_default(), fmt::add_days(ed, 1).and_hms_opt(0, 0, 0).unwrap_or_default())
        } else {
            let (sh, sm) = parse_time(&self.start_time.text).ok_or("The start time can't be read. Try 9:30 or 9:30pm")?;
            let (eh, em) = parse_time(&self.end_time.text).ok_or("The end time can't be read. Try 10:30 or 10:30pm")?;
            let s = sd.and_hms_opt(sh, sm, 0).unwrap_or_default();
            let e = ed.and_hms_opt(eh, em, 0).unwrap_or_default();
            if e < s {
                return Err("The event ends before it starts".to_string());
            }
            (s, e)
        };
        let reminders = parse_reminders(&self.reminders.text)?;
        let rrule = if self.repeat == CUSTOM { self.custom_rule.clone() } else { rule_for(self.repeat, sd) };
        let calendar = self.calendars.get(self.calendar).map(|c| c.id);
        let title = self.title.text.trim().to_string();
        let notes = notes_text(&self.notes.borrow());
        match &self.kind {
            Kind::New => {
                let mut draft = json!({
                    "title": title,
                    "start": model::wall_text(start),
                    "end": model::wall_text(end),
                    "allDay": self.all_day,
                    "location": self.location.text.trim(),
                    "notes": notes,
                    "task": self.task,
                    "reminders": reminders,
                });
                if let Some(id) = calendar {
                    draft["calendar"] = json!(id);
                }
                if let Some(r) = rrule {
                    draft["rrule"] = json!(r);
                }
                Ok(Save::New { draft, title })
            }
            Kind::Edit { master, occurrence, recurring } => {
                let mut fields = json!({
                    "title": title,
                    "start": model::wall_text(start),
                    "end": model::wall_text(end),
                    "allDay": self.all_day,
                    "location": self.location.text.trim(),
                    "reminders": reminders,
                });
                if notes != self.first_notes {
                    fields["notes"] = json!(notes);
                }
                if self.repeat != self.first_repeat {
                    fields["rrule"] = json!(rrule.unwrap_or_default());
                }
                if self.calendar != self.first_calendar {
                    if let Some(id) = calendar {
                        fields["calendar"] = json!(id);
                    }
                }
                Ok(Save::Edit { master: *master, occurrence: occurrence.clone(), recurring: *recurring, fields, title })
            }
        }
    }

    /// What a date or time field comes to, said beside it: how a date is read, how long the
    /// event is, or that it cannot be read.
    fn reading(&self, field: Field) -> Option<(String, bool)> {
        let date = |s: &str| fmt::parse_date(s, self.today);
        let (sd, ed) = (date(&self.start_date.text), date(&self.end_date.text));
        match field {
            Field::StartDate | Field::StartTime => {
                if sd.is_none() || (!self.all_day && parse_time(&self.start_time.text).is_none()) {
                    return Some(("?".to_string(), true));
                }
                let read = sd.map(fmt::day_long)?;
                (read != self.start_date.text.trim()).then_some((read, false))
            }
            _ => {
                let (Some(sd), Some(ed)) = (sd, ed) else { return Some(("?".to_string(), true)) };
                let minutes = if self.all_day {
                    ((ed - sd).num_days() + 1) * 1440
                } else {
                    let (Some((sh, sm)), Some((eh, em))) = (parse_time(&self.start_time.text), parse_time(&self.end_time.text)) else {
                        return Some(("?".to_string(), true));
                    };
                    (ed - sd).num_days() * 1440 + (eh as i64 * 60 + em as i64) - (sh as i64 * 60 + sm as i64)
                };
                if minutes < 0 || (self.all_day && minutes == 0) {
                    return Some(("before it starts".to_string(), true));
                }
                Some((if self.all_day && minutes == 1440 { "1 day".to_string() } else { fmt::length(minutes) }, false))
            }
        }
    }

    /// Draws the form. Answers its card, and where the text cursor goes.
    pub fn draw(&self, buf: &mut Buffer, area: Rect, app: &App, hits: &mut Hits) -> (Rect, Option<(u16, u16)>) {
        let theme = app.theme;
        // The rows, each a field or two that share it, with its height.
        let notes_h = if area.height >= 26 { 4 } else { 2 };
        let rows: [(&[Field], Icon, &str, u16); 9] = [
            (&[Field::Title], Icon::Calendar, "Title", 1),
            (&[Field::AllDay], Icon::Today, "All day", 1),
            (&[Field::StartDate, Field::StartTime], Icon::Clock, "Starts", 1),
            (&[Field::EndDate, Field::EndTime], Icon::Clock, "Ends", 1),
            (&[Field::Location], Icon::Where, "Where", 1),
            (&[Field::Notes], Icon::Notes, "Notes", notes_h),
            (&[Field::Calendar], Icon::Month, "Calendar", 1),
            (&[Field::Repeat], Icon::Repeat, "Repeats", 1),
            (&[Field::Reminders], Icon::Bell, "Reminders", 1),
        ];
        // A blank row between each, where there is room for them.
        let content: u16 = rows.iter().map(|(_, _, _, h)| h).sum();
        let gap = u16::from(area.height >= content + rows.len() as u16 + 8);
        let full = content + gap * (rows.len() as u16 - 1);
        let w = 72.min(area.width.saturating_sub(2));
        let r = centered(w, (full + 8).min(area.height.saturating_sub(1)), area);
        hits.push((r, Hit::Card));
        let tint = self.calendars.get(self.calendar).map_or(theme.accent, |c| theme.cal(c.color));
        let inner = popup(buf, &theme, r, tint);
        let (icon, heading) = match (&self.kind, self.task) {
            (Kind::New, false) => (Icon::Add, "New event"),
            (Kind::New, true) => (Icon::Add, "New task"),
            (Kind::Edit { .. }, false) => (Icon::Edit, "Edit event"),
            (Kind::Edit { .. }, true) => (Icon::Edit, "Edit task"),
        };
        bold(buf, inner.x, inner.y, &app.icons.label(icon, heading), inner.width, theme.strong);
        let foot_y = inner.bottom().saturating_sub(1);
        let body = Rect::new(inner.x, inner.y + 2, inner.width, foot_y.saturating_sub(inner.y + 3));

        let focus = self.field();
        // Scrolled so the field in use is in sight, when the form is taller than its room.
        let (mut y, mut focus_end) = (0u16, 0u16);
        for (fields, _, _, h) in &rows {
            if fields.contains(&focus) {
                focus_end = y + h;
            }
            y += h + gap;
        }
        let skip = focus_end.saturating_sub(body.height);

        let label_w = if app.icons.nerd { 14 } else { 11 };
        let x = body.x + label_w;
        let value_w = body.width.saturating_sub(label_w);
        let mut cursor = None;
        let mut top = 0u16;
        for (fields, icon, label, h) in rows {
            let (from, to) = (top, top + h);
            top = to + gap;
            if from < skip || to > skip + body.height {
                continue;
            }
            let y = body.y + from - skip;
            let here = fields.contains(&focus);
            let label = if app.icons.nerd { app.icons.label(icon, label) } else { label.to_string() };
            if here {
                bold(buf, body.x, y, &label, label_w - 1, theme.accent);
            } else {
                put(buf, body.x, y, &label, label_w - 1, theme.muted);
            }
            let line = Rect::new(x, y, value_w, 1);
            match fields[0] {
                Field::Title => cursor = cursor.or(field(buf, &theme, line, &self.title, if self.task { "What to do" } else { "What is it?" }, here)),
                Field::Location => cursor = cursor.or(field(buf, &theme, line, &self.location, "", here)),
                Field::Reminders => cursor = cursor.or(field(buf, &theme, line, &self.reminders, "the calendar's own (or 10, 1h, 1d)", here)),
                Field::AllDay => {
                    // A switch: its knob to the right, in colour, when it is on.
                    let on = if here { theme.accent } else { mix(theme.raised, theme.accent, 0.75) };
                    let (bg, knob) = if self.all_day { (on, 3) } else { (mix(theme.raised, theme.text, 0.22), 1) };
                    pill(buf, &app.icons, x, y, "   ", bg, bg);
                    put(buf, x + knob, y, "●", 1, if self.all_day { theme.on(bg) } else { theme.text });
                    put(buf, x + 6, y, if self.all_day { "yes" } else { "no" }, value_w.saturating_sub(6), theme.text);
                }
                Field::StartDate | Field::EndDate => {
                    let (date, time, at) = if fields[0] == Field::StartDate { (&self.start_date, &self.start_time, Field::StartTime) } else { (&self.end_date, &self.end_time, Field::EndTime) };
                    let date_w = 19.min(value_w);
                    cursor = cursor.or(field(buf, &theme, Rect::new(x, y, date_w, 1), date, "", focus == fields[0]));
                    let mut next = x + date_w + 1;
                    if !self.all_day && next + 10 <= line.right() {
                        cursor = cursor.or(field(buf, &theme, Rect::new(next, y, 10, 1), time, "", focus == at));
                        next += 11;
                    }
                    if let Some((text, bad)) = self.reading(fields[0]) {
                        put(buf, next + 1, y, &text, line.right().saturating_sub(next + 1), if bad { theme.red } else { theme.muted });
                    }
                }
                Field::Notes => {
                    let space = Rect::new(x, y, value_w, h);
                    let under = bg_at(buf, x, y, theme.raised);
                    let bg = mix(under, theme.bg, if here { 0.75 } else { 0.25 });
                    fill(buf, space, bg);
                    let mut notes = self.notes.borrow_mut();
                    notes.set_style(Style::default().fg(color(theme.text)).bg(color(bg)));
                    notes.set_cursor_style(if here { Style::default().add_modifier(Modifier::REVERSED) } else { Style::default() });
                    Widget::render(&*notes, Rect::new(x + 1, y, value_w.saturating_sub(2), h), buf);
                }
                Field::Calendar => match self.calendars.get(self.calendar) {
                    Some(c) => {
                        put(buf, x, y, "●", 1, theme.cal(c.color));
                        self.choice(buf, app, x + 2, line, &c.title, here, hits);
                    }
                    None => {
                        put(buf, x, y, "(no calendar)", value_w, theme.red);
                    }
                },
                _ => {
                    let name = if self.repeat == CUSTOM {
                        format!("Custom: {}", self.custom_rule.as_deref().map(fmt::rrule_words).unwrap_or_default())
                    } else {
                        REPEATS[self.repeat.min(CUSTOM - 1)].to_string()
                    };
                    self.choice(buf, app, x, line, &name, here, hits);
                }
            }
        }

        // The foot: Save, then what is wrong or the keys.
        let saving = focus == Field::SaveButton;
        let save = app.icons.label(Icon::Good, "Save");
        let save = save.trim_start_matches("✓ ");
        let (fg, bg) = if saving { (theme.on(theme.accent), theme.accent) } else { (theme.text, mix(theme.raised, theme.accent, 0.35)) };
        let end = pill(buf, &app.icons, inner.x, foot_y, save, fg, bg);
        hits.push((Rect::new(inner.x, foot_y, pill_width(save), 1), Hit::Key(KeyCode::F(2))));
        let rest = Rect::new(end + 2, foot_y, inner.right().saturating_sub(end + 2), 1);
        match &self.error {
            Some(e) => {
                put(buf, rest.x, foot_y, e, rest.width, theme.red);
            }
            None => {
                let hints: [KeyHint; 4] = [("tab", "next", Some(KeyCode::Tab)), ("ctrl-s", "save", Some(KeyCode::F(2))), ("esc", "cancel", Some(KeyCode::Esc)), ("← →", "choose", None)];
                keys(buf, &theme, &app.icons, rest, &hints, hits);
            }
        }
        (r, cursor)
    }

    /// One of several choices, with arrows to change it while it is in use.
    #[allow(clippy::too_many_arguments)]
    fn choice(&self, buf: &mut Buffer, app: &App, x: u16, line: Rect, text: &str, here: bool, hits: &mut Hits) {
        let theme = app.theme;
        let room = line.right().saturating_sub(x);
        if !here {
            put(buf, x, line.y, text, room, theme.text);
            return;
        }
        put(buf, x, line.y, "◂", 1, theme.accent);
        let used = bold(buf, x + 2, line.y, text, room.saturating_sub(4), theme.text);
        put(buf, x + used + 3, line.y, "▸", 1, theme.accent);
        hits.push((Rect::new(x, line.y, 2, 1), Hit::Key(KeyCode::Left)));
        hits.push((Rect::new(x + 2, line.y, used + 2, 1), Hit::Key(KeyCode::Right)));
    }
}
