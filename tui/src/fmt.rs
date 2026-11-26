//! How times, days and repeats are written, for the screen and for the commands alike.

use chrono::{Datelike, NaiveDate, NaiveDateTime, Timelike, Weekday};

use crate::model::Instance;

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
