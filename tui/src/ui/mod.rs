//! Drawing. Each view draws straight into the frame's buffer and notes, in `hits`, which
//! rectangle shows what, so a mouse click can be matched to a day, an event or a key.
//!
//! A frame is built in layers: the page, what animates it, the dimming behind a popup, the
//! popup, and last the message. The whole frame is in truecolor until [`Theme::finish`].

pub mod agenda;
pub mod clock;
pub mod editor;
pub mod fx;
pub mod grid;
pub mod icons;
pub mod input;
pub mod kit;
pub mod month;
pub mod panes;
pub mod popups;
pub mod sidebar;
pub mod spans;
pub mod theme;
pub mod year;

use chrono::{Local, NaiveDate, NaiveDateTime};
use crossterm::event::KeyCode;
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use ratatui::Frame;
use throbber_widgets_tui::{Throbber, ThrobberState, WhichUse, BRAILLE_EIGHT};

use crate::app::{App, Mode, Pane, View};
use crate::fmt;
use crate::model::Instance;
use crate::ui::fx::Fx;
use crate::ui::icons::Icon;
pub use crate::ui::kit::width;
use crate::ui::kit::{bold, fill, keys, pill, pill_width, put, KeyHint};
use crate::ui::theme::{mix, Theme};

/// What a spot on the screen stands for.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Hit {
    /// A day: a month cell, a year cell, a week column, a day of the sidebar's month.
    Day(NaiveDate),
    /// An event shown on a day: the day and its place in that day's list.
    Event(NaiveDate, usize),
    /// A row of the agenda, by its place among the agenda's events.
    AgendaRow(usize),
    /// A view's tab.
    Tab(View),
    /// A row of the open pane (tasks, calendars).
    Row(usize),
    /// A row of the open popup's list.
    Result(usize),
    /// A calendar in the sidebar.
    Calendar(usize),
    /// The sidebar's tasks.
    Tasks,
    /// A key shown on screen: clicking it presses it.
    Key(KeyCode),
    /// A popup's card, where a click means nothing but is not outside it either.
    Card,
}

pub type Hits = Vec<(Rect, Hit)>;

/// Where the parts of the screen go.
struct Layout {
    sidebar: Option<Rect>,
    pane: Option<Rect>,
    header: Rect,
    page: Rect,
    footer: Rect,
}

fn layout(area: Rect, app: &App) -> Layout {
    let pane_w = if app.pane.is_some() { 38u16.min(area.width / 2) } else { 0 };
    let side_w = if app.sidebar && area.width >= sidebar::WIDTH + pane_w + 66 && area.height >= 16 { sidebar::WIDTH } else { 0 };
    let main = Rect::new(area.x + side_w, area.y, area.width - side_w - pane_w, area.height);
    // Room to breathe, where there is room.
    let gap = u16::from(area.height >= 26);
    let edge = if main.width >= 70 { 2 } else { 0 };
    let inner = Rect::new(main.x + edge, main.y, main.width - edge * 2, main.height);
    let header = Rect::new(inner.x, inner.y + gap, inner.width, 1);
    let footer = Rect::new(inner.x, inner.bottom() - 1, inner.width, 1);
    let top = header.bottom() + gap;
    Layout {
        sidebar: (side_w > 0).then(|| Rect::new(area.x, area.y, side_w, area.height)),
        pane: (pane_w > 0).then(|| Rect::new(main.right(), area.y, pane_w, area.height)),
        header,
        page: Rect::new(inner.x, top, inner.width, (footer.y - gap).saturating_sub(top)),
        footer,
    }
}

pub fn draw(f: &mut Frame, app: &App, fx: &mut Fx, hits: &mut Hits) {
    let cursor = render(f.buffer_mut(), app, fx, hits);
    if let Some(at) = cursor {
        f.set_cursor_position(at);
    }
}

/// Draws a whole frame; answers where the text cursor goes, if there is one.
pub fn render(buf: &mut Buffer, app: &App, fx: &mut Fx, hits: &mut Hits) -> Option<(u16, u16)> {
    let area = buf.area;
    let theme = app.theme;
    fill(buf, area, theme.bg);
    if area.width < 30 || area.height < 8 {
        bold(buf, area.x, area.y, "Make the window larger", area.width, theme.red);
        theme.finish(buf);
        return None;
    }
    fx.begin(app);
    if matches!(app.mode, Mode::Clock) {
        clock::draw(buf, area, app);
        fx.page(app, area, buf);
        theme.finish(buf);
        return None;
    }

    let l = layout(area, app);
    if let Some(r) = l.sidebar {
        sidebar::draw(buf, r, app, hits);
    }
    header(buf, l.header, app, hits);
    match app.view {
        View::Month => month::draw(buf, l.page, app, hits),
        View::Week => grid::draw(buf, l.page, app, 7, hits),
        View::Day => grid::draw(buf, l.page, app, 1, hits),
        View::Agenda => agenda::draw(buf, l.page, app, hits),
        View::Year => year::draw(buf, l.page, app, hits),
    }
    footer(buf, l.footer, app, hits);
    fx.page(app, l.page, buf);
    if let (Some(r), Some(pane)) = (l.pane, &app.pane) {
        panes::draw(buf, r, app, pane, hits);
    }
    fx.pane(app, l.pane, buf);

    fx.backdrop(app, buf);
    let mut cursor = None;
    if popups::open(&app.mode) {
        // Nothing behind a popup can be clicked.
        hits.clear();
        let behind = fx.opening().then(|| buf.clone());
        let (card, at) = popups::draw(buf, area, app, hits);
        cursor = at;
        if let Some(behind) = behind {
            fx.card(app, card, &behind, buf);
        }
    }
    let toast = toast(buf, l.footer, app);
    fx.toast(app, toast, buf);
    theme.finish(buf);
    cursor
}

fn view_icon(v: View) -> Icon {
    match v {
        View::Month => Icon::Month,
        View::Week => Icon::Week,
        View::Day => Icon::Day,
        View::Agenda => Icon::Agenda,
        View::Year => Icon::Year,
    }
}

/// The days shown, and the views to pick from on the right.
fn header(buf: &mut Buffer, r: Rect, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    let (main, rest) = app.period_title();
    let full: Vec<String> = View::ALL.iter().map(|&v| app.icons.label(view_icon(v), v.name())).collect();
    let short: Vec<String> = View::ALL.iter().map(|v| v.name()[..1].to_string()).collect();
    let tabs_w = |names: &[String]| names.iter().map(|n| pill_width(n)).sum::<u16>();
    let title_w = (width(&main) + width(&rest) + 2) as u16;
    let names = if tabs_w(&full) + title_w + 1 <= r.width { &full } else { &short };
    let mut x = r.right().saturating_sub(tabs_w(names)).max(r.x);
    let room = x.saturating_sub(r.x + 1);
    let used = bold(buf, r.x, r.y, &main, room, theme.text);
    if used + 1 < room {
        put(buf, r.x + used + 1, r.y, &rest, room - used - 1, theme.muted);
    }
    for (v, name) in View::ALL.into_iter().zip(names) {
        let on = v == app.view;
        let (fg, bg) = if on { (theme.on(theme.accent), theme.accent) } else { (theme.muted, theme.bg) };
        let end = pill(buf, &app.icons, x, r.y, name, fg, bg);
        hits.push((Rect::new(x, r.y, end - x, 1), Hit::Tab(v)));
        x = end;
    }
}

fn footer(buf: &mut Buffer, r: Rect, app: &App, hits: &mut Hits) {
    let theme = app.theme;
    let (text, fg) = if app.syncing() {
        let spin = Throbber::default().throbber_set(BRAILLE_EIGHT).use_type(WhichUse::Spin);
        let mut state = ThrobberState::default();
        state.calc_step(1 + (app.clock_ms() / 80 % 8) as i8);
        (format!("{}syncing", spin.to_symbol_span(&state).content), theme.accent)
    } else if let Some(at) = app.last_sync() {
        (app.icons.label(Icon::Good, &format!("synced {at}")), theme.muted)
    } else {
        (String::new(), theme.muted)
    };
    let w = width(&text) as u16;
    let mut room = r;
    if w > 0 && w + 24 < r.width {
        put(buf, r.right() - w, r.y, &text, w, fg);
        room.width -= w + 2;
    }
    let key = |k: char| Some(KeyCode::Char(k));
    let hints: &[KeyHint] = match app.pane {
        Some(Pane::Tasks { .. }) => &[("space", "tick", key(' ')), ("n", "new task", key('n')), ("D", "done too", key('D')), ("T", "close", key('T'))],
        Some(Pane::Calendars { .. }) => &[("space", "show or hide", key(' ')), ("c", "close", key('c'))],
        None => &[
            ("↵", "open", Some(KeyCode::Enter)),
            ("a", "quick add", key('a')),
            ("n", "new", key('n')),
            ("/", "search", key('/')),
            ("s", "sync", key('s')),
            (":", "commands", key(':')),
            ("?", "keys", key('?')),
        ],
    };
    keys(buf, &theme, &app.icons, room, hints, hits);
}

/// The message, on a strip of its own above the keys. Answers where it is.
fn toast(buf: &mut Buffer, footer: Rect, app: &App) -> Option<Rect> {
    let theme = app.theme;
    let m = app.message.as_ref()?;
    let (icon, c) = if m.error { (Icon::Bad, theme.red) } else { (Icon::Good, theme.green) };
    let text = app.icons.label(icon, &m.text.replace(['\n', '\r'], " "));
    let w = (width(&text) as u16 + 4).min(footer.width);
    let h = if footer.y >= 24 { 3 } else { 1 };
    let r = Rect::new(footer.right() - w, footer.y - h, w, h);
    fill(buf, r, theme.tint(theme.raised, c, 0.18));
    for y in r.top()..r.bottom() {
        kit::set(buf, r.x, y, "▎", c);
    }
    bold(buf, r.x + 2, r.y + h / 2, &text, w.saturating_sub(3), theme.ink(c));
    Some(r)
}

/// Now, to the minute.
pub fn now() -> NaiveDateTime {
    Local::now().naive_local()
}

/// An event's title with what goes before it: whether a task is done, its own icon.
pub fn event_title(app: &App, e: &Instance) -> String {
    let title = fmt::title(&e.title);
    if e.task {
        return app.icons.label(if e.done { Icon::Done } else { Icon::Task }, title);
    }
    match app.icons.event(e.icon.as_deref(), &e.title) {
        Some(i) => format!("{i} {title}"),
        None => title.to_string(),
    }
}

/// Whether an event is behind us, done or called off, and so drawn faintly.
pub fn faded(e: &Instance, now: NaiveDateTime) -> bool {
    if e.task {
        return e.done;
    }
    e.cancelled() || e.e.max(e.s) <= now
}

pub fn struck(e: &Instance) -> bool {
    e.cancelled() || (e.task && e.done)
}

/// A section heading in the sidebar and the panes.
pub fn heading(buf: &mut Buffer, theme: &Theme, x: u16, y: u16, text: &str, max: u16) {
    bold(buf, x, y, &text.to_uppercase(), max, theme.faint);
}

/// A bar `done` of the way along (0 to 1), to an eighth of a column.
pub fn progress(buf: &mut Buffer, r: Rect, done: f32, c: theme::Rgb) {
    let under = kit::bg_at(buf, r.x, r.y, c);
    fill(buf, r, mix(under, c, 0.25));
    let eighths = (r.width as f32 * 8.0 * done.clamp(0.0, 1.0)).round() as u16;
    fill(buf, Rect::new(r.x, r.y, eighths / 8, 1), c);
    if eighths % 8 > 0 {
        kit::set(buf, r.x + eighths / 8, r.y, ["", "▏", "▎", "▍", "▌", "▋", "▊", "▉"][(eighths % 8) as usize], c);
    }
}
