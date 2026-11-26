//! The event editor: a form for a new event or task, or for changing one. What it builds is
//! the core's draft (for `save`) or its fields (for `edit`).

use chrono::{Datelike, NaiveDate, NaiveDateTime, Timelike};
use crossterm::event::{KeyCode, KeyEvent, KeyModifiers};
use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};
use ratatui::widgets::{Block, BorderType, Borders, Clear};
use ratatui::Frame;
use serde_json::{json, Value};

use crate::fmt;
use crate::model::{self, ItemDetail};
use crate::ui::input::Input;
use crate::ui::{fill, put, Theme};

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
    notes: Input,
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
}

fn date_text(d: NaiveDate) -> String {
    model::day_text(d)
}

fn time_text(t: NaiveDateTime) -> String {
    format!("{:02}:{:02}", t.hour(), t.minute())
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

impl Editor {
    pub fn new_event(day: NaiveDate, hour: u32, length_min: i64, calendars: Vec<CalChoice>, default: Option<i64>, task: bool) -> Editor {
        let start = day.and_hms_opt(hour.min(23), 0, 0).unwrap_or_default();
        let end = start + chrono::Duration::minutes(length_min.max(5));
        let calendar = default.and_then(|id| calendars.iter().position(|c| c.id == id)).unwrap_or(0);
        Editor {
            kind: Kind::New,
            task,
            title: Input::default(),
            all_day: task,
            start_date: Input::new(&date_text(start.date())),
            start_time: Input::new(&time_text(start)),
            end_date: Input::new(&date_text(end.date())),
            end_time: Input::new(&time_text(end)),
            location: Input::default(),
            notes: Input::default(),
            calendars,
            calendar,
            repeat: 0,
            custom_rule: None,
            reminders: Input::default(),
            focus: 0,
            error: None,
            first_repeat: 0,
            first_calendar: calendar,
        }
    }

    pub fn edit(d: &ItemDetail, calendars: Vec<CalChoice>) -> Editor {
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
            start_time: Input::new(&time_text(start)),
            end_date: Input::new(&date_text(end_shown.date())),
            end_time: Input::new(&time_text(end_shown)),
            location: Input::new(&d.location),
            notes: Input::new(&d.notes),
            calendars,
            calendar,
            repeat,
            custom_rule: if repeat == CUSTOM { d.rrule.clone() } else { None },
            reminders: Input::new(&reminders_text(&d.reminders)),
            focus: 0,
            error: None,
            first_repeat: repeat,
            first_calendar: calendar,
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
            Field::Notes => Some(&mut self.notes),
            Field::Reminders => Some(&mut self.reminders),
            _ => None,
        }
    }

    pub fn paste(&mut self, s: &str) {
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
        let sd = model::parse_day(&self.start_date.text).ok_or("The start date is not a date (2026-12-03)")?;
        let ed = model::parse_day(&self.end_date.text).ok_or("The end date is not a date (2026-12-03)")?;
        let (start, end) = if self.all_day {
            if ed < sd {
                return Err("The event ends before it starts".to_string());
            }
            // The core's whole-day end is the midnight after the last day.
            (sd.and_hms_opt(0, 0, 0).unwrap_or_default(), fmt::add_days(ed, 1).and_hms_opt(0, 0, 0).unwrap_or_default())
        } else {
            let (sh, sm) = parse_time(&self.start_time.text).ok_or("The start time is not a time (09:30)")?;
            let (eh, em) = parse_time(&self.end_time.text).ok_or("The end time is not a time (10:30)")?;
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
        match &self.kind {
            Kind::New => {
                let mut draft = json!({
                    "title": title,
                    "start": model::wall_text(start),
                    "end": model::wall_text(end),
                    "allDay": self.all_day,
                    "location": self.location.text.trim(),
                    "notes": self.notes.text,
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
                    "notes": self.notes.text,
                    "reminders": reminders,
                });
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

    pub fn draw(&self, f: &mut Frame, area: Rect, theme: &Theme) {
        let w = 66u16.min(area.width);
        let h = 19u16.min(area.height);
        let r = crate::ui::centered(w, h, area);
        f.render_widget(Clear, r);
        let heading = match (&self.kind, self.task) {
            (Kind::New, false) => " New event ",
            (Kind::New, true) => " New task ",
            (Kind::Edit { .. }, false) => " Edit event ",
            (Kind::Edit { .. }, true) => " Edit task ",
        };
        let block = Block::default().borders(Borders::ALL).border_type(BorderType::Rounded).title(heading).border_style(Style::default().fg(theme.accent()));
        let inner = block.inner(r);
        f.render_widget(block, r);
        let buf = f.buffer_mut();
        let label_w = 12u16;
        let value_x = inner.x + label_w;
        let value_w = inner.width.saturating_sub(label_w + 1);
        let mut cursor: Option<(u16, u16)> = None;
        let rows: [(Field, &str); 12] = [
            (Field::Title, "Title"),
            (Field::AllDay, "All day"),
            (Field::StartDate, "Starts"),
            (Field::StartTime, "  at"),
            (Field::EndDate, "Ends"),
            (Field::EndTime, "  at"),
            (Field::Location, "Location"),
            (Field::Notes, "Notes"),
            (Field::Calendar, "Calendar"),
            (Field::Repeat, "Repeat"),
            (Field::Reminders, "Reminders"),
            (Field::SaveButton, ""),
        ];
        for (n, (field, label)) in rows.iter().enumerate() {
            let y = inner.y + n as u16;
            if y >= inner.y + inner.height.saturating_sub(2) {
                break;
            }
            let focused = self.field() == *field;
            let label_style = if focused { Style::default().fg(theme.accent()).add_modifier(Modifier::BOLD) } else { theme.dim() };
            put(buf, inner.x + 1, y, label, label_w - 1, label_style);
            let value_style = if focused { Style::default().add_modifier(Modifier::UNDERLINED) } else { Style::default() };
            let text_field = |input: &Input| -> (String, u16) { input.view(value_w as usize) };
            match field {
                Field::AllDay => {
                    put(buf, value_x, y, if self.all_day { "[x]" } else { "[ ]" }, value_w, value_style);
                }
                Field::StartTime | Field::EndTime if self.all_day => {
                    put(buf, value_x, y, "—", value_w, theme.dim());
                }
                Field::Calendar => match self.calendars.get(self.calendar) {
                    Some(c) => {
                        put(buf, value_x, y, "●", 1, Style::default().fg(theme.cal(c.color)));
                        let text = if focused { format!("◀ {} ▶", c.title) } else { c.title.clone() };
                        put(buf, value_x + 2, y, &text, value_w.saturating_sub(2), value_style);
                    }
                    None => put(buf, value_x, y, "(no calendar)", value_w, theme.error()),
                },
                Field::Repeat => {
                    let name = if self.repeat == CUSTOM {
                        format!("Custom: {}", self.custom_rule.as_deref().map(fmt::rrule_words).unwrap_or_default())
                    } else {
                        REPEATS[self.repeat.min(CUSTOM - 1)].to_string()
                    };
                    let text = if focused { format!("◀ {name} ▶") } else { name };
                    put(buf, value_x, y, &text, value_w, value_style);
                }
                Field::SaveButton => {
                    let style = if focused { theme.selected().add_modifier(Modifier::BOLD) } else { Style::default().add_modifier(Modifier::BOLD) };
                    put(buf, value_x, y, "[ Save ]", value_w, style);
                }
                _ => {
                    let input = match field {
                        Field::Title => &self.title,
                        Field::StartDate => &self.start_date,
                        Field::StartTime => &self.start_time,
                        Field::EndDate => &self.end_date,
                        Field::EndTime => &self.end_time,
                        Field::Location => &self.location,
                        Field::Notes => &self.notes,
                        _ => &self.reminders,
                    };
                    let (shown, col) = text_field(input);
                    if focused {
                        fill(buf, Rect::new(value_x, y, value_w, 1), Style::default().bg(theme.rgb(0x30, 0x30, 0x30)));
                        cursor = Some((value_x + col, y));
                    }
                    let style = if focused { Style::default().bg(theme.rgb(0x30, 0x30, 0x30)) } else { Style::default() };
                    put(buf, value_x, y, &shown, value_w, style);
                    if *field == Field::Reminders && input.text.is_empty() && !focused {
                        put(buf, value_x, y, "calendar's own (10, 1h, 1d)", value_w, theme.dim());
                    }
                }
            }
        }
        let foot_y = inner.y + inner.height.saturating_sub(1);
        match &self.error {
            Some(e) => put(buf, inner.x + 1, foot_y, e, inner.width.saturating_sub(2), theme.error()),
            None => put(buf, inner.x + 1, foot_y, "Tab next · ←/→ choose · Ctrl-S save · Esc cancel", inner.width.saturating_sub(2), theme.dim()),
        }
        if let Some((x, y)) = cursor {
            f.set_cursor_position((x, y));
        }
    }
}
