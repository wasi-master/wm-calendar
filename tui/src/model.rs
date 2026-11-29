//! The core's answers as Rust types (native/API.md). Times arrive as wall-time text and are
//! read into chrono values once, by [`Instance::prepare`] and its kin.

use chrono::{NaiveDate, NaiveDateTime};
use serde::de::DeserializeOwned;
use serde::{Deserialize, Serialize};
use serde_json::Value;

/// "2026-12-03T10:00", with seconds or a fraction when there are any; a bare day is its midnight.
pub fn parse_wall(s: &str) -> Option<NaiveDateTime> {
    let s = s.trim();
    for f in ["%Y-%m-%dT%H:%M", "%Y-%m-%dT%H:%M:%S", "%Y-%m-%dT%H:%M:%S%.f"] {
        if let Ok(t) = NaiveDateTime::parse_from_str(s, f) {
            return Some(t);
        }
    }
    parse_day(s).and_then(|d| d.and_hms_opt(0, 0, 0))
}

pub fn parse_day(s: &str) -> Option<NaiveDate> {
    NaiveDate::parse_from_str(s.trim(), "%Y-%m-%d").ok()
}

pub fn wall_text(t: NaiveDateTime) -> String {
    t.format("%Y-%m-%dT%H:%M").to_string()
}

pub fn day_text(d: NaiveDate) -> String {
    d.format("%Y-%m-%d").to_string()
}

/// Reads a JSON value into `T`, naming what it was when it does not fit.
pub fn from_value<T: DeserializeOwned>(v: Value, what: &str) -> anyhow::Result<T> {
    serde_json::from_value(v).map_err(|e| anyhow::anyhow!("Unexpected {what} from the calendar core: {e}"))
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Status {
    #[serde(default)]
    pub calendars: i64,
    #[serde(default)]
    pub data_dir: String,
    #[serde(default)]
    pub zone: String,
    #[serde(default)]
    pub today: String,
    #[serde(default)]
    pub first_day: String,
    #[serde(default)]
    pub use24h: bool,
    #[serde(default)]
    pub default_length: i64,
    #[serde(default)]
    pub default_calendar: Option<i64>,
    #[serde(default)]
    pub secrets: String,
    #[serde(default)]
    pub accounts: i64,
    #[serde(default)]
    pub data_version: i64,
}

impl Status {
    /// Monday 0 to Sunday 6, the day weeks start on.
    pub fn week_start(&self) -> chrono::Weekday {
        match self.first_day.as_str() {
            "SUNDAY" => chrono::Weekday::Sun,
            "SATURDAY" => chrono::Weekday::Sat,
            "TUESDAY" => chrono::Weekday::Tue,
            "WEDNESDAY" => chrono::Weekday::Wed,
            "THURSDAY" => chrono::Weekday::Thu,
            "FRIDAY" => chrono::Weekday::Fri,
            _ => chrono::Weekday::Mon,
        }
    }
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Calendar {
    pub id: i64,
    pub title: String,
    pub color: i64,
    pub writable: bool,
    pub visible: bool,
    #[serde(default)]
    pub default: bool,
    #[serde(default = "yes")]
    pub events: bool,
    #[serde(default)]
    pub tasks: bool,
    #[serde(default)]
    pub source: String,
}

fn yes() -> bool {
    true
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Instance {
    pub item: i64,
    pub master: i64,
    pub occurrence: String,
    pub calendar: i64,
    pub title: String,
    #[serde(default)]
    pub location: String,
    pub color: i64,
    pub start: String,
    pub end: String,
    pub all_day: bool,
    #[serde(default)]
    pub task: bool,
    #[serde(default)]
    pub done: bool,
    #[serde(default)]
    pub recurring: bool,
    #[serde(default)]
    pub read_only: bool,
    #[serde(default)]
    pub start_day: String,
    #[serde(default)]
    pub end_day: String,
    #[serde(default = "yes")]
    pub busy: bool,
    #[serde(default)]
    pub status: String,
    /// An emoji, or the id of one of the phone's stickers.
    #[serde(default)]
    pub icon: Option<String>,
    #[serde(skip)]
    pub s: NaiveDateTime,
    #[serde(skip)]
    pub e: NaiveDateTime,
    #[serde(skip)]
    pub first: NaiveDate,
    #[serde(skip)]
    pub last: NaiveDate,
}

impl Instance {
    /// Reads the times once, after the instance arrived.
    pub fn prepare(&mut self) {
        self.s = parse_wall(&self.start).unwrap_or_default();
        self.e = parse_wall(&self.end).unwrap_or(self.s);
        self.first = parse_day(&self.start_day).unwrap_or(self.s.date());
        self.last = parse_day(&self.end_day).unwrap_or(self.first).max(self.first);
    }

    pub fn touches(&self, d: NaiveDate) -> bool {
        self.first <= d && d <= self.last
    }

    pub fn cancelled(&self) -> bool {
        self.status == "CANCELLED"
    }
}

pub fn instances(v: Value) -> anyhow::Result<Vec<Instance>> {
    let mut list: Vec<Instance> = from_value(v, "events")?;
    for i in &mut list {
        i.prepare();
    }
    Ok(list)
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Task {
    pub id: i64,
    pub title: String,
    pub calendar: i64,
    #[serde(default)]
    pub color: Option<i64>,
    #[serde(default)]
    pub due: Option<String>,
    #[serde(default)]
    pub all_day: bool,
    pub done: bool,
    #[serde(default)]
    pub priority: i64,
    #[serde(default)]
    pub notes: String,
    #[serde(default)]
    pub recurring: bool,
    #[serde(default)]
    pub group: String,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Digest {
    pub date: String,
    pub count: i64,
    pub busy_minutes: i64,
    #[serde(default)]
    pub colors: Vec<i64>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Parsed {
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub start: Option<String>,
    #[serde(default)]
    pub end: Option<String>,
    #[serde(default)]
    pub all_day: bool,
    #[serde(default)]
    pub rrule: Option<String>,
    #[serde(default)]
    pub location: Option<String>,
    #[serde(default)]
    pub reminders: Vec<i64>,
}

#[derive(Debug, Clone, Deserialize, Serialize, PartialEq)]
pub struct UndoToken {
    pub group: i64,
    pub label: String,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Attendee {
    pub email: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub partstat: String,
    #[serde(default)]
    pub organizer: bool,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ItemDetail {
    pub id: i64,
    pub master: i64,
    pub uid: String,
    pub calendar: i64,
    #[serde(default)]
    pub calendar_title: Option<String>,
    #[serde(default)]
    pub color: Option<i64>,
    #[serde(default)]
    pub task: bool,
    #[serde(default)]
    pub done: bool,
    pub title: String,
    #[serde(default)]
    pub location: String,
    #[serde(default)]
    pub notes: String,
    #[serde(default)]
    pub url: String,
    pub all_day: bool,
    pub start: String,
    pub end: String,
    #[serde(default)]
    pub zone: Option<String>,
    pub occurrence: String,
    #[serde(default)]
    pub recurring: bool,
    #[serde(default)]
    pub rrule: Option<String>,
    #[serde(default)]
    pub reminders: Vec<i64>,
    #[serde(default)]
    pub attendees: Vec<Attendee>,
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub read_only: bool,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncRun {
    pub account: i64,
    #[serde(default)]
    pub at: String,
    pub ok: bool,
    #[serde(default)]
    pub message: Option<String>,
    #[serde(default)]
    pub added: i64,
    #[serde(default)]
    pub updated: i64,
    #[serde(default)]
    pub removed: i64,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Account {
    pub id: i64,
    pub kind: String,
    pub label: String,
    #[serde(default)]
    pub state: String,
    #[serde(default)]
    pub last_success: Option<String>,
    #[serde(default)]
    pub last_error: Option<String>,
    #[serde(default)]
    pub syncable: bool,
    #[serde(default)]
    pub next_due: Option<String>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryEntry {
    pub at: String,
    pub actor: String,
    pub op: String,
    #[serde(default)]
    pub undone: bool,
    #[serde(default)]
    pub after: Option<Brief>,
    #[serde(default)]
    pub before: Option<Brief>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Brief {
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub start: String,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Preview {
    #[serde(default)]
    pub affected: Option<i64>,
    #[serde(default)]
    pub overrides_lost: i64,
    #[serde(default)]
    pub notified: i64,
}
