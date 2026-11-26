//! The year: twelve small months, each day shaded by how full it is (the core's digests).

use std::collections::HashMap;

use chrono::{Datelike, NaiveDate};
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::style::{Modifier, Style};

use crate::app::App;
use crate::fmt;
use crate::model::{self, Digest};
use crate::ui::{chip_text, put, Hit, Hits};

/// 0 for an empty day up to 4 for a full one: by busy hours, or by count for whole-day events.
fn level(d: &Digest) -> u8 {
    if d.count == 0 {
        return 0;
    }
    let by_time = match d.busy_minutes {
        0 => 1,
        1..=120 => 1,
        121..=300 => 2,
        301..=480 => 3,
        _ => 4,
    };
    let by_count = match d.count {
        1 => 1,
        2 | 3 => 2,
        4 | 5 => 3,
        _ => 4,
    };
    by_time.max(by_count)
}

pub fn draw(buf: &mut Buffer, area: Rect, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    let year = app.cursor.year();
    let today = app.today();
    let ws = app.status.week_start();
    let by_day: HashMap<NaiveDate, &Digest> = app.digests.iter().filter_map(|d| model::parse_day(&d.date).map(|day| (day, d))).collect();

    // A small month is 7 days of 3 columns, a title and a row of initials, and six weeks.
    let (mw, mh) = (22u16, 8u16);
    let footer = 2u16;
    let usable_h = area.height.saturating_sub(footer);
    let cols = [4u16, 3, 2, 1]
        .into_iter()
        .find(|&c| c * mw <= area.width && (12 / c) * mh <= usable_h)
        .unwrap_or(if area.width >= 3 * mw { 3 } else { 1 });
    let rows = 12u16.div_ceil(cols);
    let gap_x = if cols > 1 { (area.width.saturating_sub(cols * mw)) / cols } else { 0 };

    for m in 0..12u16 {
        let (r, c) = (m / cols, m % cols);
        let x = area.x + c * (mw + gap_x) + gap_x / 2;
        let y = area.y + r * mh;
        if y + 2 > area.y + usable_h || r >= rows {
            continue;
        }
        let Some(first) = NaiveDate::from_ymd_opt(year, m as u32 + 1, 1) else { continue };
        let title_style = if app.cursor.month() == m as u32 + 1 { Style::default().fg(theme.accent()).add_modifier(Modifier::BOLD) } else { Style::default().add_modifier(Modifier::BOLD) };
        put(buf, x + 1, y, fmt::month_name(m as u32 + 1), mw - 1, title_style);
        let start = fmt::week_start(first, ws);
        for k in 0..7 {
            let d = fmt::add_days(start, k);
            put(buf, x + 1 + k as u16 * 3, y + 1, &fmt::weekday_short(d.weekday())[..2], 2, theme.dim());
        }
        for w in 0..6u16 {
            let row_y = y + 2 + w;
            if row_y >= area.y + usable_h {
                break;
            }
            for k in 0..7u16 {
                let d = fmt::add_days(start, (w * 7 + k) as i64);
                if d.month() != first.month() {
                    continue;
                }
                let cx = x + 1 + k * 3;
                let lv = by_day.get(&d).map(|g| level(g)).unwrap_or(0);
                let mut style = Style::default().bg(theme.heat(lv));
                style = style.fg(if lv >= 3 { theme.rgb(0, 0, 0) } else { theme.rgb(0xDD, 0xDD, 0xDD) });
                if d == today {
                    style = theme.today();
                }
                if d == app.cursor {
                    style = style.add_modifier(Modifier::REVERSED | Modifier::BOLD);
                }
                put(buf, cx, row_y, &format!("{:>2}", d.day()), 2, style);
                hits.push((Rect::new(cx, row_y, 3, 1), Hit::Day(d)));
            }
        }
    }

    // The selected day, under the months.
    let fy = area.y + area.height.saturating_sub(footer);
    if fy < area.y + area.height {
        let list = app.day_events(app.cursor);
        let mut text = format!("{}: ", fmt::day_long(app.cursor));
        if list.is_empty() {
            text.push_str("nothing");
        } else {
            let parts: Vec<String> = list.iter().take(6).map(|&i| chip_text(&app.events[i], app.cursor, app.h24())).collect();
            text.push_str(&parts.join(" · "));
            if list.len() > 6 {
                text.push_str(&format!(" · +{}", list.len() - 6));
            }
        }
        put(buf, area.x + 1, fy + 1, &text, area.width.saturating_sub(2), Style::default());
        let legend_x = area.x + area.width.saturating_sub(22);
        if area.width > 60 {
            put(buf, legend_x, fy, "less", 4, theme.dim());
            for l in 0..5u8 {
                put(buf, legend_x + 5 + l as u16 * 2, fy, "  ", 2, Style::default().bg(theme.heat(l)));
            }
            put(buf, legend_x + 16, fy, "more", 4, theme.dim());
        }
    }
}
