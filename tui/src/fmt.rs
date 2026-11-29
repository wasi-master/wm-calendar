//! How times, days and repeats are written, for the screen and for the commands alike.

use chrono::{Datelike, NaiveDate, NaiveDateTime, Timelike, Weekday};

use crate::model::{self, Instance};

/// "09:30", or "9:30am" on a 12-hour clock.
pub fn hm(t: NaiveDateTime, h24: bool) -> String {
    hm_parts(t.hour(), t.minute(), h24)
}

pub fn hm_parts(h: u32, m: u32, h24: bool) -> String {
    if h24 {
        format!("{h:02}:{m:02}")
    } else {
        let h12 = if h % 12 == 0 { 12 } else { h % 12 };
        let ap = if h < 12 { "am" } else { "pm" };
        if m == 0 {
            format!("{h12}{ap}")
        } else {
            format!("{h12}:{m:02}{ap}")
        }
    }
}

/// An hour for the time grid's gutter: "09" or "9am".
pub fn hour_label(h: u32, h24: bool) -> String {
    if h24 {
        format!("{h:02}:00")
    } else {
        hm_parts(h, 0, false)
    }
}

/// "Thu 3 Dec 2026".
pub fn day_long(d: NaiveDate) -> String {
    d.format("%a %-d %b %Y").to_string()
}

/// "Thu 3 Dec".
pub fn day_short(d: NaiveDate) -> String {
    d.format("%a %-d %b").to_string()
}

pub fn month_name(m: u32) -> &'static str {
    const NAMES: [&str; 12] = [
        "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December",
    ];
    NAMES[((m.max(1) - 1) % 12) as usize]
}

pub fn weekday_short(w: Weekday) -> &'static str {
    match w {
        Weekday::Mon => "Mon",
        Weekday::Tue => "Tue",
        Weekday::Wed => "Wed",
        Weekday::Thu => "Thu",
        Weekday::Fri => "Fri",
        Weekday::Sat => "Sat",
        Weekday::Sun => "Sun",
    }
}

/// The RFC 5545 code of a weekday: "MO".
pub fn weekday_code(w: Weekday) -> &'static str {
    match w {
        Weekday::Mon => "MO",
        Weekday::Tue => "TU",
        Weekday::Wed => "WE",
        Weekday::Thu => "TH",
        Weekday::Fri => "FR",
        Weekday::Sat => "SA",
        Weekday::Sun => "SU",
    }
}

/// An instance's time as a list shows it on day `d`: "all day", "10:00–11:00", "…–11:00".
pub fn span_on(i: &Instance, d: NaiveDate, h24: bool) -> String {
    if i.all_day {
        return "all day".to_string();
    }
    let starts = i.s.date() == d;
    let ends = i.e.date() == d || (i.e.date() == d.succ_opt().unwrap_or(d) && i.e.hour() == 0 && i.e.minute() == 0);
    match (starts, ends) {
        (true, true) if i.s == i.e => hm(i.s, h24),
        (true, true) => format!("{}–{}", hm(i.s, h24), hm(i.e, h24)),
        (true, false) => format!("{}–…", hm(i.s, h24)),
        (false, true) => format!("…–{}", hm(i.e, h24)),
        (false, false) => "all day".to_string(),
    }
}

/// A repeat rule in words where it is a common one, else the rule itself.
pub fn rrule_words(rule: &str) -> String {
    let mut freq = "";
    let mut interval = 1;
    let mut byday = "";
    let mut other = false;
    for part in rule.trim().trim_start_matches("RRULE:").split(';') {
        let (k, v) = part.split_once('=').unwrap_or((part, ""));
        match k {
            "FREQ" => freq = v,
            "INTERVAL" => interval = v.parse().unwrap_or(1),
            "BYDAY" => byday = v,
            "BYMONTHDAY" | "BYMONTH" | "WKST" => {}
            _ => other = true,
        }
    }
    if other {
        return rule.to_string();
    }
    let every = |one: &str, many: &str| if interval == 1 { format!("every {one}") } else { format!("every {interval} {many}") };
    match freq {
        "DAILY" => every("day", "days"),
        "WEEKLY" if byday == "MO,TU,WE,TH,FR" => "every weekday".to_string(),
        "WEEKLY" => every("week", "weeks"),
        "MONTHLY" => every("month", "months"),
        "YEARLY" => every("year", "years"),
        _ => rule.to_string(),
    }
}

/// Minutes before as people say it: "10 min", "1 h", "1 day".
pub fn reminder_words(m: i64) -> String {
    if m < 0 {
        return format!("{} min after", -m);
    }
    if m >= 1440 && m % 1440 == 0 {
        let d = m / 1440;
        return if d == 1 { "1 day".to_string() } else { format!("{d} days") };
    }
    if m >= 60 && m % 60 == 0 {
        return format!("{} h", m / 60);
    }
    format!("{m} min")
}

/// The first day of the week holding `d`, weeks starting on `start`.
pub fn week_start(d: NaiveDate, start: Weekday) -> NaiveDate {
    let back = (7 + d.weekday().num_days_from_monday() as i64 - start.num_days_from_monday() as i64) % 7;
    add_days(d, -back)
}

pub fn add_days(d: NaiveDate, n: i64) -> NaiveDate {
    d.checked_add_signed(chrono::Duration::days(n)).unwrap_or(d)
}

/// The same day `n` months on, or the month's last day where it is shorter.
pub fn add_months(d: NaiveDate, n: i32) -> NaiveDate {
    let total = d.year() * 12 + d.month0() as i32 + n;
    let (y, m) = (total.div_euclid(12), total.rem_euclid(12) as u32 + 1);
    let mut day = d.day();
    loop {
        if let Some(x) = NaiveDate::from_ymd_opt(y, m, day) {
            return x;
        }
        if day <= 28 {
            return d;
        }
        day -= 1;
    }
}

/// An event's title, or words for one without.
pub fn title(t: &str) -> &str {
    if t.is_empty() {
        "(no title)"
    } else {
        t
    }
}

/// "Thu 3 Dec 2026, 10:00–11:00", from a start and an end as the core gives them.
pub fn when(all_day: bool, start: &str, end: &str, h24: bool) -> String {
    let (Some(s), Some(e)) = (model::parse_wall(start), model::parse_wall(end)) else {
        return start.to_string();
    };
    if all_day {
        let last = add_days(e.date(), -1).max(s.date());
        return if last == s.date() { format!("{}, all day", day_long(s.date())) } else { format!("{} to {}, all day", day_long(s.date()), day_long(last)) };
    }
    if s.date() == e.date() {
        format!("{}, {}–{}", day_long(s.date()), hm(s, h24), hm(e, h24))
    } else {
        format!("{} {} to {} {}", day_long(s.date()), hm(s, h24), day_long(e.date()), hm(e, h24))
    }
}

/// "1 h 40 min", "25 min", "2 days".
pub fn length(minutes: i64) -> String {
    let m = minutes.max(0);
    if m >= 48 * 60 {
        return format!("{} days", m / 1440);
    }
    match (m / 60, m % 60) {
        (0, m) => format!("{m} min"),
        (h, 0) => format!("{h} h"),
        (h, m) => format!("{h} h {m} min"),
    }
}

/// How far off `t` is from `now`: "now", "in 25 min", "tomorrow at 9am", "Mon at 9am".
pub fn until(t: NaiveDateTime, now: NaiveDateTime, h24: bool) -> String {
    // Part of a minute counts as a whole one: at 15:59:30, 16:00 is a minute off.
    let minutes = ((t - now).num_seconds() + 59).div_euclid(60);
    if minutes <= 0 {
        "now".to_string()
    } else if t.date() == now.date() || minutes < 6 * 60 {
        format!("in {}", length(minutes))
    } else if t.date() == add_days(now.date(), 1) {
        format!("tomorrow at {}", hm(t, h24))
    } else {
        format!("{} at {}", weekday_short(t.weekday()), hm(t, h24))
    }
}

/// A day as someone types it: "2026-12-03", "3 Dec", "Thu 3 Dec 2026", "Dec 3", "today",
/// "tomorrow", "friday" (the next one), "+3". Without a year it is the one nearest ahead.
pub fn parse_date(s: &str, today: NaiveDate) -> Option<NaiveDate> {
    let t = s.trim().to_lowercase().replace(',', " ");
    if let Some(d) = model::parse_day(&t) {
        return Some(d);
    }
    if let Some(n) = t.strip_prefix('+') {
        let n: i64 = n.trim().parse().ok()?;
        return today.checked_add_signed(chrono::Duration::try_days(n)?);
    }
    match t.as_str() {
        "today" => return Some(today),
        "tomorrow" => return Some(add_days(today, 1)),
        _ => {}
    }
    let mut words: Vec<&str> = t.split_whitespace().collect();
    let weekday = words.first().and_then(|w| if w.len() >= 3 { w.parse::<Weekday>().ok() } else { None });
    if let Some(w) = weekday {
        words.remove(0);
        if words.is_empty() {
            let ahead = (w.num_days_from_monday() as i64 - today.weekday().num_days_from_monday() as i64).rem_euclid(7);
            return Some(add_days(today, if ahead == 0 { 7 } else { ahead }));
        }
    }
    let month = |w: &str| if w.len() >= 3 { w.parse::<chrono::Month>().ok().map(|m| m.number_from_month()) } else { None };
    let (a, b, year) = match words.as_slice() {
        [a, b] => (*a, *b, None),
        [a, b, y] => (*a, *b, Some(y.parse::<i32>().ok().filter(|y| (1000..=9999).contains(y))?)),
        _ => return None,
    };
    let (day, month) = match (month(a), month(b)) {
        (Some(m), None) => (b.parse().ok()?, m),
        (None, Some(m)) => (a.parse().ok()?, m),
        _ => return None,
    };
    match year {
        Some(y) => NaiveDate::from_ymd_opt(y, month, day),
        None => {
            let this = NaiveDate::from_ymd_opt(today.year(), month, day);
            match this {
                Some(d) if (today - d).num_days() <= 183 => Some(d),
                _ => NaiveDate::from_ymd_opt(today.year() + 1, month, day).or(this),
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn day(y: i32, m: u32, d: u32) -> NaiveDate {
        NaiveDate::from_ymd_opt(y, m, d).unwrap()
    }

    #[test]
    fn dates_are_read_as_people_type_them() {
        let today = day(2026, 11, 27); // a Friday
        for (s, want) in [
            ("2026-12-03", day(2026, 12, 3)),
            ("Thu 3 Dec 2026", day(2026, 12, 3)),
            ("3 december", day(2026, 12, 3)),
            ("Dec 3, 2027", day(2027, 12, 3)),
            ("today", today),
            (" Tomorrow ", day(2026, 11, 28)),
            ("fri", day(2026, 12, 4)),
            ("sunday", day(2026, 11, 29)),
            ("+3", day(2026, 11, 30)),
            // The nearest ahead, though a recent day stays in this year.
            ("5 jan", day(2027, 1, 5)),
            ("1 nov", day(2026, 11, 1)),
        ] {
            assert_eq!(parse_date(s, today), Some(want), "{s}");
        }
        for s in ["", "31 feb 2026", "3", "dec", "3 4", "3 dec 26", "+x", "+99999999999999", "ju 5", "fri fri"] {
            assert_eq!(parse_date(s, today), None, "{s}");
        }
    }

    #[test]
    fn what_the_editor_shows_reads_back_as_the_same_day() {
        let mut d = day(2024, 1, 1);
        while d < day(2028, 1, 1) {
            assert_eq!(parse_date(&day_long(d), day(2026, 11, 27)), Some(d));
            d = add_days(d, 1);
        }
    }

    #[test]
    fn lengths_and_waits_in_words() {
        let now = day(2026, 11, 27).and_hms_opt(16, 20, 30).unwrap();
        let at = |d: u32, h: u32, m: u32| day(2026, 11, d).and_hms_opt(h, m, 0).unwrap();
        assert_eq!(length(100), "1 h 40 min");
        assert_eq!(length(60), "1 h");
        assert_eq!(length(4 * 1440), "4 days");
        assert_eq!(until(at(27, 16, 21), now, false), "in 1 min");
        assert_eq!(until(at(27, 16, 20), now, false), "now");
        assert_eq!(until(at(27, 18, 0), now, false), "in 1 h 40 min");
        assert_eq!(until(at(28, 9, 0), now, false), "tomorrow at 9am");
        assert_eq!(until(at(30, 9, 0), now, true), "Mon at 09:00");
    }
}
