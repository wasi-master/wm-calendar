//! The big clock: the time in large digits, what is on now and how far through it is, and
//! what is next. Something to leave on a spare screen.

use chrono::Timelike;
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::style::{Color, Style};
use ratatui::text::Line;
use ratatui::widgets::Widget;
use tui_big_text::{BigText, PixelSize};

use crate::app::App;
use crate::fmt;
use crate::ui::icons::Icon;
use crate::ui::kit::{bold, centered, put, width};
use crate::ui::theme::{color, mix};
use crate::ui::{event_title, now, progress};

pub fn draw(buf: &mut Buffer, area: Rect, app: &App) {
    let theme = app.theme;
    let now = now();
    let time = if app.h24() {
        format!("{:02}:{:02}", now.hour(), now.minute())
    } else {
        format!("{}:{:02}", now.hour12().1, now.minute())
    };
    let len = time.len() as u16;
    let (size, w, h) = if area.width >= len * 8 + 4 && area.height >= 20 { (PixelSize::Full, len * 8, 8) } else { (PixelSize::Quadrant, len * 4, 4) };
    let total = h + 8;
    let top = area.y + area.height.saturating_sub(total) / 2;
    let digits = Rect::new(area.x + area.width.saturating_sub(w) / 2, top, w, h).intersection(area);
    // The digits are drawn in one colour, then shaded from top to bottom.
    let ink = color(theme.accent);
    BigText::builder().pixel_size(size).style(Style::default().fg(ink)).lines(vec![Line::from(time)]).build().render(digits, buf);
    for y in digits.top()..digits.bottom() {
        let t = (y - digits.top()) as f32 / digits.height.max(2) as f32;
        let shade = color(mix(mix(theme.accent, theme.strong, 0.35), theme.accent, t));
        for x in digits.left()..digits.right() {
            let c = &mut buf[(x, y)];
            if c.fg == ink {
                c.set_fg(shade);
            }
            if c.bg == Color::Reset {
                c.set_bg(color(theme.bg));
            }
        }
    }

    let middle = |buf: &mut Buffer, y: u16, s: &str, strong: bool| {
        let x = area.x + area.width.saturating_sub(width(s) as u16) / 2;
        if y >= area.bottom() {
            return;
        }
        if strong {
            bold(buf, x, y, s, area.width, theme.text);
        } else {
            put(buf, x, y, s, area.width, theme.muted);
        }
    };
    let mut y = top + h + 1;
    middle(buf, y, &now.format("%A %-d %B").to_string(), false);
    y += 2;
    if let Some(e) = app.on_now(now) {
        let left = fmt::length(((e.e - now).num_seconds() + 59) / 60);
        middle(buf, y, &format!("{}  ·  {left} left", event_title(app, e)), true);
        let bar = centered(40, 1, Rect::new(area.x, y + 1, area.width, 1));
        if bar.y < area.bottom() {
            let total = (e.e - e.s).num_seconds().max(1) as f32;
            progress(buf, bar, (now - e.s).num_seconds() as f32 / total, theme.cal(e.color));
        }
        y += 3;
    }
    match app.up_next(now) {
        Some(e) => middle(buf, y, &app.icons.label(Icon::Next, &format!("{} {}", event_title(app, e), fmt::until(e.s, now, app.h24()))), false),
        None => middle(buf, y, "Nothing else this week", false),
    }
}
