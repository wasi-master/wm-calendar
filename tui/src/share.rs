//! An event as something to hand over: text for the clipboard, and a VEVENT for a QR code,
//! which a phone's camera offers to add to its calendar.

use chrono::{DateTime, Local, NaiveDateTime, TimeZone, Utc};

use crate::fmt;
use crate::model::{self, ItemDetail};

/// The longest title or place a QR code carries: more makes it too dense to scan.
const LONGEST: usize = 80;

fn stamp<T: TimeZone>(t: NaiveDateTime, zone: &T) -> String {
    match zone.from_local_datetime(&t).earliest() {
        Some(at) => DateTime::<Utc>::from_naive_utc_and_offset(at.naive_utc(), Utc).format("%Y%m%dT%H%M%SZ").to_string(),
        // A wall time the clocks skip: left without a zone.
        None => t.format("%Y%m%dT%H%M%S").to_string(),
    }
}

fn escape(s: &str) -> String {
    let cut: String = s.chars().take(LONGEST).collect();
    cut.replace('\\', "\\\\").replace(';', "\\;").replace(',', "\\,").replace("\r\n", "\\n").replace(['\n', '\r'], "\\n")
}

fn vevent_in<T: TimeZone>(d: &ItemDetail, zone: &T) -> Option<String> {
    let (s, e) = (model::parse_wall(&d.start)?, model::parse_wall(&d.end)?);
    let (start, end) = if d.all_day {
        let last = if e.date() > s.date() { e.date() } else { fmt::add_days(s.date(), 1) };
        (format!("DTSTART;VALUE=DATE:{}", s.format("%Y%m%d")), format!("DTEND;VALUE=DATE:{}", last.format("%Y%m%d")))
    } else {
        (format!("DTSTART:{}", stamp(s, zone)), format!("DTEND:{}", stamp(e, zone)))
    };
    let mut lines = vec!["BEGIN:VEVENT".to_string(), format!("SUMMARY:{}", escape(&d.title)), start, end];
    if !d.location.is_empty() {
        lines.push(format!("LOCATION:{}", escape(&d.location)));
    }
    lines.push("END:VEVENT".to_string());
    Some(lines.join("\r\n"))
}

/// This one occurrence as a VEVENT, its times in UTC.
pub fn vevent(d: &ItemDetail) -> Option<String> {
    vevent_in(d, &Local)
}

/// The event in words.
pub fn text(d: &ItemDetail, h24: bool) -> String {
    let mut out = vec![fmt::title(&d.title).to_string(), fmt::when(d.all_day, &d.start, &d.end, h24)];
    for more in [&d.location, &d.url] {
        if !more.is_empty() {
            out.push(more.clone());
        }
    }
    if !d.notes.is_empty() {
        out.push(String::new());
        out.push(d.notes.clone());
    }
    out.join("\n")
}

#[cfg(test)]
mod tests {
    use super::*;
    use chrono::FixedOffset;

    fn item(all_day: bool, start: &str, end: &str) -> ItemDetail {
        serde_json::from_value(serde_json::json!({
            "id": 1, "master": 1, "uid": "u", "calendar": 1, "title": "Lunch, Sam; \\ me\nand you", "location": "Cafe",
            "allDay": all_day, "start": start, "end": end, "occurrence": start, "notes": "Bring cash"
        }))
        .unwrap()
    }

    #[test]
    fn timed_events_are_in_utc() {
        let v = vevent_in(&item(false, "2026-11-27T01:30", "2026-11-27T02:30"), &FixedOffset::east_opt(6 * 3600).unwrap()).unwrap();
        assert!(v.contains("DTSTART:20261126T193000Z\r\nDTEND:20261126T203000Z"), "{v}");
        assert!(v.contains("SUMMARY:Lunch\\, Sam\\; \\\\ me\\nand you\r\n"), "{v}");
        assert!(v.starts_with("BEGIN:VEVENT\r\n") && v.ends_with("LOCATION:Cafe\r\nEND:VEVENT"), "{v}");
    }

    #[test]
    fn whole_days_keep_their_exclusive_end() {
        let v = vevent_in(&item(true, "2026-11-30T00:00", "2026-12-04T00:00"), &Utc).unwrap();
        assert!(v.contains("DTSTART;VALUE=DATE:20261130\r\nDTEND;VALUE=DATE:20261204"), "{v}");
        assert!(vevent_in(&item(true, "not a date", ""), &Utc).is_none());
    }

    #[test]
    fn the_text_has_what_someone_needs() {
        let t = text(&item(false, "2026-11-27T13:00", "2026-11-27T14:00"), false);
        assert!(t.contains("Fri 27 Nov 2026, 1pm–2pm\nCafe\n\nBring cash"), "{t}");
    }
}
