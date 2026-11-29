//! What moves: a page sweeps in from the side it was turned from, a view gathers itself, a
//! pane and a message slide in, and a popup fades up while the page behind it dims.
//!
//! Drawing knows nothing of this. Each frame, [`Fx`] compares what is on screen with what was
//! and starts what the difference calls for. With animations off it starts nothing.

use std::time::Instant;

use chrono::NaiveDate;
use ratatui::buffer::Buffer;
use ratatui::layout::Rect;
use tachyonfx::{fx, Duration, Effect, Interpolation, Motion};

use crate::app::{App, Mode, Pane, View};
use crate::ui::popups;
use crate::ui::theme::{color, mix, rgb_of, Theme};

#[derive(Clone, Copy, PartialEq)]
struct Page {
    view: View,
    start: NaiveDate,
    clock: bool,
    area: Rect,
}

pub struct Fx {
    last: Instant,
    dt: Duration,
    active: bool,
    page: Option<Page>,
    page_fx: Option<Effect>,
    pane: Option<bool>,
    pane_fx: Option<Effect>,
    toast: u64,
    toast_fx: Option<Effect>,
    /// Which popup is open, how far the page behind it has dimmed, and how far it has come up.
    popup: u8,
    dim: f32,
    up: f32,
}

impl Default for Fx {
    fn default() -> Fx {
        Fx {
            last: Instant::now(),
            dt: Duration::from_millis(0),
            active: false,
            page: None,
            page_fx: None,
            pane: None,
            pane_fx: None,
            toast: 0,
            toast_fx: None,
            popup: 0,
            dim: 0.0,
            up: 1.0,
        }
    }
}

fn run(effect: &mut Option<Effect>, dt: Duration, buf: &mut Buffer, area: Rect) {
    if let Some(e) = effect {
        e.process(dt, buf, area);
        if e.done() {
            *effect = None;
        }
    }
}

impl Fx {
    /// Whether the next frame is wanted soon.
    pub fn running(&self) -> bool {
        self.active
    }

    /// Starts a frame: how long since the last one, and how open a popup is by now.
    pub fn begin(&mut self, app: &App) {
        // After a rest, time starts again with the first moving frame, or it would be over
        // before it was seen.
        let ms = if self.active { self.last.elapsed().as_millis().min(60) as u32 } else { 0 };
        self.last = Instant::now();
        self.dt = Duration::from_millis(ms);
        let popup = popups::kind(&app.mode);
        if popup != self.popup {
            self.popup = popup;
            self.up = 0.0;
        }
        let s = ms as f32 / 1000.0;
        if !app.motion {
            self.dim = if popup > 0 { 1.0 } else { 0.0 };
            self.up = 1.0;
            self.page_fx = None;
            self.pane_fx = None;
            self.toast_fx = None;
        } else if popup > 0 {
            self.dim = (self.dim + s / 0.18).min(1.0);
            self.up = (self.up + s / 0.18).min(1.0);
        } else {
            self.dim = (self.dim - s / 0.12).max(0.0);
            self.up = 1.0;
        }
        self.update();
    }

    fn update(&mut self) {
        let dimming = if self.popup > 0 { self.dim < 1.0 || self.up < 1.0 } else { self.dim > 0.0 };
        self.active = dimming || self.page_fx.is_some() || self.pane_fx.is_some() || self.toast_fx.is_some();
    }

    pub fn page(&mut self, app: &App, area: Rect, buf: &mut Buffer) {
        let now = Page { view: app.view, start: app.page_start(), clock: matches!(app.mode, Mode::Clock), area };
        let was = self.page.replace(now);
        if let Some(was) = was.filter(|w| *w != now && app.motion) {
            let bg = color(app.theme.bg);
            self.page_fx = if was.clock != now.clock || was.view != now.view {
                Some(fx::coalesce((240, Interpolation::QuadOut)))
            } else if was.start != now.start && self.page_fx.is_none() {
                let way = if now.start > was.start { Motion::RightToLeft } else { Motion::LeftToRight };
                Some(fx::sweep_in(way, 24, 0, bg, (200, Interpolation::QuadOut)))
            } else {
                // Turned again before the last turn was over (a key held down), or resized:
                // what is there is shown at once.
                None
            };
        }
        run(&mut self.page_fx, self.dt, buf, area);
        self.update();
    }

    pub fn pane(&mut self, app: &App, area: Option<Rect>, buf: &mut Buffer) {
        let now = app.pane.as_ref().map(|p| matches!(p, Pane::Tasks { .. }));
        if now != self.pane {
            self.pane = now;
            self.pane_fx = (now.is_some() && app.motion).then(|| fx::sweep_in(Motion::RightToLeft, 10, 0, color(app.theme.side), (180, Interpolation::QuadOut)));
        }
        match area {
            Some(r) => run(&mut self.pane_fx, self.dt, buf, r),
            None => self.pane_fx = None,
        }
        self.update();
    }

    pub fn toast(&mut self, app: &App, area: Option<Rect>, buf: &mut Buffer) {
        let now = app.message.as_ref().map_or(0, |m| m.id);
        if now != self.toast {
            self.toast = now;
            self.toast_fx = (now != 0 && app.motion).then(|| fx::sweep_in(Motion::RightToLeft, 12, 0, color(app.theme.bg), (220, Interpolation::QuadOut)));
        }
        match area {
            Some(r) => run(&mut self.toast_fx, self.dt, buf, r),
            None => self.toast_fx = None,
        }
        self.update();
    }

    /// Dims the page behind a popup.
    pub fn backdrop(&self, app: &App, buf: &mut Buffer) {
        if self.dim <= 0.0 {
            return;
        }
        let theme: Theme = app.theme;
        let (to, most) = if theme.light { ((70, 76, 92), 0.45) } else { (mix(theme.bg, (0, 0, 0), 0.7), 0.6) };
        let t = most * ease(self.dim);
        for c in buf.content.iter_mut() {
            let (fg, bg) = (rgb_of(c.fg, theme.text), rgb_of(c.bg, theme.bg));
            c.set_fg(color(mix(fg, to, t))).set_bg(color(mix(bg, to, t)));
        }
    }

    /// Whether a popup is still coming up, and so needs what is behind it.
    pub fn opening(&self) -> bool {
        self.up < 1.0
    }

    /// Fades a popup, with its shadow, in over what was behind it.
    pub fn card(&self, app: &App, card: Rect, behind: &Buffer, buf: &mut Buffer) {
        let t = ease(self.up);
        let r = Rect::new(card.x, card.y, card.width + 2, card.height + 1).intersection(buf.area);
        for y in r.top()..r.bottom() {
            for x in r.left()..r.right() {
                let under = rgb_of(behind[(x, y)].bg, app.theme.bg);
                let c = &mut buf[(x, y)];
                let (fg, bg) = (rgb_of(c.fg, app.theme.text), rgb_of(c.bg, app.theme.bg));
                c.set_fg(color(mix(under, fg, t))).set_bg(color(mix(under, bg, t)));
            }
        }
    }
}

fn ease(t: f32) -> f32 {
    1.0 - (1.0 - t).powi(3)
}
