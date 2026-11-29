//! The full-screen calendar: its state, the keys and the mouse, and what each does through the
//! core. Drawing is in ui/.

use std::cell::Cell;
use std::io::{self, IsTerminal, Stdout};
use std::sync::mpsc::{self, Receiver, TryRecvError};
use std::sync::Arc;
use std::thread;
use std::time::{Duration, Instant};

use anyhow::Result;
use chrono::{Datelike, Local, NaiveDate, NaiveDateTime, Timelike};
use crossterm::clipboard::CopyToClipboard;
use crossterm::event::{
    self, DisableBracketedPaste, DisableMouseCapture, EnableBracketedPaste, EnableMouseCapture, Event, KeyCode, KeyEvent, KeyEventKind, KeyModifiers, MouseButton, MouseEvent,
    MouseEventKind,
};
use crossterm::execute;
use crossterm::terminal::{disable_raw_mode, enable_raw_mode, Clear, ClearType, EnterAlternateScreen, LeaveAlternateScreen};
use ratatui::backend::CrosstermBackend;
use ratatui::Terminal;
use serde_json::{json, Value};

use crate::commands::{self, Action};
use crate::ffi::Core;
use crate::fmt;
use crate::model::{self, Account, Calendar, Digest, HistoryEntry, Instance, ItemDetail, Parsed, Preview, Status, SyncRun, Task};
use crate::share;
use crate::ui::editor::{CalChoice, Editor, EditorAction, Save};
use crate::ui::fx::Fx;
use crate::ui::icons::Icons;
use crate::ui::input::Input;
use crate::ui::theme::{self, Theme};
use crate::ui::{self, Hit, Hits};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum View {
    Month,
    Week,
    Day,
    Agenda,
    Year,
}

impl View {
    pub const ALL: [View; 5] = [View::Month, View::Week, View::Day, View::Agenda, View::Year];

    pub fn name(self) -> &'static str {
        match self {
            View::Month => "Month",
            View::Week => "Week",
            View::Day => "Day",
            View::Agenda => "Agenda",
            View::Year => "Year",
        }
    }

    fn index(self) -> usize {
        View::ALL.iter().position(|v| *v == self).unwrap_or(0)
    }

    fn step(self, by: i32) -> View {
        let n = View::ALL.len() as i32;
        View::ALL[(self.index() as i32 + by).rem_euclid(n) as usize]
    }
}

pub struct Message {
    pub text: String,
    pub error: bool,
    /// Tells one message from the next, so each comes in with its own animation.
    pub id: u64,
    at: Instant,
}

pub enum Pane {
    Tasks { sel: usize, show_done: bool },
    Calendars { sel: usize },
}

pub struct Detail {
    pub inst: Instance,
    pub item: Option<ItemDetail>,
    pub error: Option<String>,
    pub history: Option<Vec<HistoryEntry>>,
    /// How far the details are scrolled; drawing holds it to what there is.
    pub scroll: Cell<u16>,
}

/// The command palette.
pub struct Palette {
    pub input: Input,
    /// Places in [`commands::COMMANDS`], best first, with what matched in each name.
    pub found: Vec<(usize, Vec<usize>)>,
    pub sel: usize,
}

/// The theme picker. The theme under the cursor is shown at once; Esc goes back to `before`.
pub struct Themes {
    pub list: Vec<(String, String)>,
    pub sel: usize,
    before: String,
}

pub struct Qr {
    pub title: String,
    pub when: String,
    pub data: String,
    /// The details it was opened from, to go back to.
    back: Option<Box<Detail>>,
}

pub struct QuickAdd {
    pub input: Input,
    pub parsed: Option<Parsed>,
    pub error: Option<String>,
    pub task: bool,
}

pub struct Search {
    pub input: Input,
    pub results: Vec<Instance>,
    pub sel: usize,
    pub error: Option<String>,
}

/// What a scope prompt will do once a scope is picked.
pub enum Pending {
    Delete,
    Edit(Value),
}

pub struct ScopePrompt {
    pub pending: Pending,
    pub master: i64,
    pub occurrence: String,
    pub title: String,
    pub sel: usize,
    /// What THIS, FOLLOWING and ALL would do, where the core could say.
    pub previews: Vec<Option<Preview>>,
}

pub struct Confirm {
    pub text: String,
    pub master: i64,
    pub occurrence: String,
    pub title: String,
}

pub struct Accounts {
    pub list: Vec<Account>,
    pub sel: usize,
}

pub enum Mode {
    Normal,
    Help(Cell<u16>),
    Palette(Palette),
    Themes(Themes),
    Clock,
    Qr(Qr),
    Detail(Detail),
    Editor(Box<Editor>),
    QuickAdd(QuickAdd),
    Search(Search),
    Scope(ScopePrompt),
    Confirm(Confirm),
    Accounts(Accounts),
}

pub const SCOPES: [&str; 3] = ["THIS", "FOLLOWING", "ALL"];

pub struct App {
    core: Arc<Core>,
    pub status: Status,
    pub theme: Theme,
    theme_key: String,
    light_terminal: bool,
    late_reply: LateReply,
    pub icons: Icons,
    pub sidebar: bool,
    pub motion: bool,
    pub view: View,
    pub cursor: NaiveDate,
    /// The selected event: its place in the cursor day's list, or in the agenda.
    pub sel: usize,
    pub calendars: Vec<Calendar>,
    pub events: Vec<Instance>,
    loaded: Option<(NaiveDate, NaiveDate)>,
    /// The week from today, whatever days are on screen: what is on now and what is next.
    soon: Vec<Instance>,
    soon_day: Option<NaiveDate>,
    pub digests: Vec<Digest>,
    digest_year: Option<i32>,
    pub tasks: Vec<Task>,
    pub mode: Mode,
    pub pane: Option<Pane>,
    pub message: Option<Message>,
    messages: u64,
    started: Instant,
    data_version: i64,
    last_poll: Instant,
    sync_rx: Option<Receiver<Result<Value>>>,
    last_sync: Option<String>,
    pub hits: Hits,
    last_click: Option<(Instant, u16, u16)>,
    /// The first hour the week and day grids show, and how many hours they had room for.
    pub grid_top: Cell<u32>,
    pub grid_hours: Cell<u32>,
    /// The agenda's first row on screen.
    pub agenda_top: Cell<usize>,
    quit: bool,
}

pub fn run(core: Core, status: Status) -> Result<()> {
    let mut app = App::new(Arc::new(core), status);
    app.load_settings();
    enable_raw_mode()?;
    let mut stdout = io::stdout();
    // Cleared here and not with `Terminal::clear`, which asks where the cursor is and fails in a
    // terminal that does not answer.
    if let Err(e) = execute!(stdout, EnterAlternateScreen, Clear(ClearType::All), EnableMouseCapture, EnableBracketedPaste) {
        restore();
        return Err(e.into());
    }
    // A panic leaves the terminal as it found it before the message is printed.
    let hook = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |info| {
        restore();
        hook(info);
    }));
    let result = (|| -> Result<()> {
        let mut terminal = Terminal::new(CrosstermBackend::new(stdout))?;
        app.main_loop(&mut terminal)
    })();
    restore();
    result
}

/// Whether the terminal's background is light, if it says. Asked before the calendar takes
/// the screen.
fn light_terminal() -> Option<bool> {
    if !io::stdin().is_terminal() || !io::stdout().is_terminal() {
        return None;
    }
    let mut options = terminal_colorsaurus::QueryOptions::default();
    options.timeout = Duration::from_millis(300);
    let mode = terminal_colorsaurus::theme_mode(options).ok()?;
    Some(matches!(mode, terminal_colorsaurus::ThemeMode::Light))
}

/// Catches an answer to [`light_terminal`] that comes after it stopped waiting, as over a slow
/// connection or from a terminal only now on screen. `ESC ] 11 ; rgb:1e1e/1e1e/2e2e ESC \`
/// reads as keys, and among them are the ones for search, edit and delete.
#[derive(Default)]
struct LateReply {
    waiting: bool,
    /// When the answer's last key came, while in the middle of one.
    last: Option<Instant>,
}

impl LateReply {
    /// Whether a key is part of an answer and so not for the calendar.
    fn takes(&mut self, k: &KeyEvent, now: Instant) -> bool {
        let is = |c, m| k.code == KeyCode::Char(c) && k.modifiers == m;
        // The whole answer comes at once, so a key after a pause was typed.
        if self.last.take().is_some_and(|t| now.duration_since(t) < Duration::from_millis(100)) {
            if is('\\', KeyModifiers::ALT) || is('g', KeyModifiers::CONTROL) {
                return true;
            }
            if matches!(k.code, KeyCode::Char(c) if c.is_ascii_hexdigit() || "rgb:;/".contains(c)) {
                self.last = Some(now);
                return true;
            }
        }
        if self.waiting && is(']', KeyModifiers::ALT) {
            self.last = Some(now);
            return true;
        }
        false
    }
}

fn restore() {
    let _ = execute!(io::stdout(), DisableBracketedPaste, DisableMouseCapture, LeaveAlternateScreen, crossterm::cursor::Show);
    // The terminal sends mouse reports until it reads that. Any still on their way would be
    // typed into the shell, so they are read here, before raw mode goes and they would show.
    let end = Instant::now() + Duration::from_millis(300);
    while Instant::now() < end && event::poll(Duration::from_millis(50)).unwrap_or(false) {
        if event::read().is_err() {
            break;
        }
    }
    let _ = disable_raw_mode();
}

impl App {
    fn new(core: Arc<Core>, status: Status) -> App {
        let today = Local::now().date_naive();
        let now_hour = Local::now().hour();
        App {
            core,
            data_version: status.data_version,
            status,
            theme: Theme::named("auto", false, theme::truecolor()),
            theme_key: "auto".to_string(),
            light_terminal: false,
            late_reply: LateReply::default(),
            icons: Icons::detect(None),
            sidebar: true,
            motion: true,
            view: View::Month,
            cursor: today,
            sel: 0,
            calendars: Vec::new(),
            events: Vec::new(),
            loaded: None,
            soon: Vec::new(),
            soon_day: None,
            digests: Vec::new(),
            digest_year: None,
            tasks: Vec::new(),
            mode: Mode::Normal,
            pane: None,
            message: None,
            messages: 0,
            started: Instant::now(),
            last_poll: Instant::now(),
            sync_rx: None,
            last_sync: None,
            hits: Vec::new(),
            last_click: None,
            grid_top: Cell::new(now_hour.saturating_sub(2).min(14)),
            grid_hours: Cell::new(12),
            agenda_top: Cell::new(0),
            quit: false,
        }
    }

    fn load_settings(&mut self) {
        let v = self.core.call("settings_get", &Value::Null).unwrap_or(Value::Null);
        let get = |key: &str| v.get("values").and_then(|m| m.get(key)).and_then(Value::as_str);
        if let Some(v) = View::ALL.iter().find(|v| Some(v.name()) == get("tui_view")) {
            self.view = *v;
        }
        self.icons = Icons::detect(get("tui_icons"));
        self.sidebar = get("tui_sidebar") != Some("off");
        self.motion = get("tui_motion") != Some("off") && std::env::var("WMCAL_MOTION").as_deref() != Ok("off");
        let key = std::env::var("WMCAL_THEME").ok().filter(|k| !k.is_empty()).or_else(|| get("tui_theme").map(str::to_string)).unwrap_or_default();
        self.theme_key = if theme::all().iter().any(|(k, _)| *k == key) { key } else { "auto".to_string() };
        let light = light_terminal();
        self.light_terminal = light == Some(true);
        self.late_reply.waiting = light.is_none();
        self.use_theme();
    }

    fn use_theme(&mut self) {
        self.theme = Theme::named(&self.theme_key, self.light_terminal, self.theme.truecolor);
    }

    fn save_setting(&mut self, key: &str, value: &str) {
        if let Err(e) = self.core.call("settings_set", &json!({ "values": { key: value } })) {
            self.fail(e);
        }
    }

    fn main_loop(&mut self, terminal: &mut Terminal<CrosstermBackend<Stdout>>) -> Result<()> {
        self.refresh_calendars();
        self.refresh_tasks();
        let mut fx = Fx::default();
        while !self.quit {
            self.ensure_loaded();
            let mut hits = Vec::new();
            terminal.draw(|f| ui::draw(f, &*self, &mut fx, &mut hits))?;
            self.hits = hits;
            let wait = if fx.running() {
                16
            } else if self.syncing() {
                80
            } else {
                250
            };
            // Everything already typed is taken before the next frame, so a held key never
            // runs ahead of the screen.
            let mut more = event::poll(Duration::from_millis(wait))?;
            let mut taken = 0;
            while more && !self.quit {
                match event::read()? {
                    Event::Key(k) if self.late_reply.takes(&k, Instant::now()) => {}
                    Event::Key(k) if k.kind != KeyEventKind::Release => self.on_key(k),
                    Event::Mouse(m) => self.on_mouse(m),
                    Event::Paste(s) => self.on_paste(&s),
                    _ => {}
                }
                self.ensure_loaded();
                taken += 1;
                more = taken < 64 && event::poll(Duration::ZERO)?;
            }
            self.tick();
        }
        let name = self.view.name();
        self.save_setting("tui_view", name);
        Ok(())
    }

    // ---- reading ---------------------------------------------------------------------------

    pub fn today(&self) -> NaiveDate {
        Local::now().date_naive()
    }

    fn refresh_calendars(&mut self) {
        match self.core.call("calendars", &Value::Null).and_then(|v| model::from_value::<Vec<Calendar>>(v, "calendars")) {
            Ok(list) => self.calendars = list,
            Err(e) => self.fail(e),
        }
    }

    fn refresh_tasks(&mut self) {
        let show_done = matches!(self.pane, Some(Pane::Tasks { show_done: true, .. }));
        match self.core.call("tasks", &json!({ "done": show_done })).and_then(|v| model::from_value::<Vec<Task>>(v, "tasks")) {
            Ok(list) => self.tasks = list,
            Err(e) => self.fail(e),
        }
    }

    /// The days the current view shows.
    fn needed(&self) -> (NaiveDate, NaiveDate) {
        let ws = self.status.week_start();
        match self.view {
            View::Month => {
                let first = NaiveDate::from_ymd_opt(self.cursor.year(), self.cursor.month(), 1).unwrap_or(self.cursor);
                let start = fmt::week_start(first, ws);
                (start, fmt::add_days(start, 41))
            }
            View::Week => {
                let start = fmt::week_start(self.cursor, ws);
                (start, fmt::add_days(start, 6))
            }
            View::Day | View::Year => (self.cursor, self.cursor),
            View::Agenda => (self.cursor, fmt::add_days(self.cursor, 59)),
        }
    }

    /// The days to have loaded: those on screen, and the month and week the sidebar shows.
    fn load_range(&self) -> (NaiveDate, NaiveDate) {
        let (a, b) = self.needed();
        let ws = self.status.week_start();
        let month = fmt::week_start(NaiveDate::from_ymd_opt(self.cursor.year(), self.cursor.month(), 1).unwrap_or(self.cursor), ws);
        (a.min(month), b.max(fmt::add_days(month, 41)))
    }

    fn ensure_loaded(&mut self) {
        let want = self.load_range();
        let covered = matches!(self.loaded, Some((a, b)) if a <= want.0 && want.1 <= b);
        if !covered {
            match self.read_instances(want.0, want.1) {
                Ok(list) => self.events = list,
                Err(e) => {
                    self.events.clear();
                    self.fail(e);
                }
            }
            self.loaded = Some(want);
            self.clamp_sel();
        }
        let today = self.today();
        if self.soon_day != Some(today) {
            match self.read_instances(today, fmt::add_days(today, 7)) {
                Ok(list) => self.soon = list,
                Err(e) => {
                    self.soon.clear();
                    self.fail(e);
                }
            }
            self.soon_day = Some(today);
        }
        if self.view == View::Year && self.digest_year != Some(self.cursor.year()) {
            let y = self.cursor.year();
            let args = json!({ "from": format!("{y:04}-01-01"), "to": format!("{y:04}-12-31") });
            match self.core.call("digests", &args).and_then(|v| model::from_value::<Vec<Digest>>(v, "digests")) {
                Ok(list) => self.digests = list,
                Err(e) => {
                    self.digests.clear();
                    self.fail(e);
                }
            }
            self.digest_year = Some(y);
        }
    }

    fn read_instances(&self, from: NaiveDate, to: NaiveDate) -> Result<Vec<Instance>> {
        self.core.call("instances", &json!({ "from": model::day_text(from), "to": model::day_text(to) })).and_then(model::instances)
    }

    /// Has the events read again before the next frame.
    fn stale(&mut self) {
        self.loaded = None;
        self.soon_day = None;
        self.digest_year = None;
    }

    /// After any change: everything is read again before the next frame.
    fn changed(&mut self) {
        self.stale();
        self.refresh_calendars();
        self.refresh_tasks();
    }

    fn timed_soon(&self) -> impl Iterator<Item = &Instance> {
        self.soon.iter().filter(|e| !e.all_day && !e.task && !e.cancelled())
    }

    /// The event on now; of several, the one that started last.
    pub fn on_now(&self, now: NaiveDateTime) -> Option<&Instance> {
        self.timed_soon().filter(|e| e.s <= now && now < e.e).max_by_key(|e| e.s)
    }

    pub fn up_next(&self, now: NaiveDateTime) -> Option<&Instance> {
        self.timed_soon().filter(|e| e.s > now).min_by_key(|e| e.s)
    }

    /// Minutes of timed events on `d`, the part of each that falls on that day.
    pub fn busy_minutes(&self, d: NaiveDate) -> i64 {
        let (from, to) = (d.and_hms_opt(0, 0, 0).unwrap_or_default(), fmt::add_days(d, 1).and_hms_opt(0, 0, 0).unwrap_or_default());
        self.events
            .iter()
            .filter(|e| !e.all_day && !e.task && e.busy && !e.cancelled() && e.touches(d))
            .map(|e| (e.e.min(to) - e.s.max(from)).num_minutes().max(0))
            .sum()
    }

    /// The events touching `d`, as places in `events`: whole days first, then by start.
    pub fn day_events(&self, d: NaiveDate) -> Vec<usize> {
        let mut out: Vec<usize> = (0..self.events.len()).filter(|&i| self.events[i].touches(d)).collect();
        out.sort_by(|&a, &b| {
            let (x, y) = (&self.events[a], &self.events[b]);
            let xa = x.all_day || x.first < d;
            let ya = y.all_day || y.first < d;
            ya.cmp(&xa).then(x.s.cmp(&y.s)).then(x.title.cmp(&y.title))
        });
        out
    }

    /// The agenda's events in order: each with the day it is listed under.
    pub fn agenda_list(&self) -> Vec<(NaiveDate, usize)> {
        let (from, to) = self.needed();
        let mut out = Vec::new();
        let mut d = from;
        while d <= to {
            for i in self.day_events(d) {
                // A long event is listed on its first day in the agenda, and on today.
                let e = &self.events[i];
                if e.first == d || d == from || d == self.today() {
                    out.push((d, i));
                }
            }
            d = fmt::add_days(d, 1);
        }
        out
    }

    pub fn selected(&self) -> Option<Instance> {
        match self.view {
            View::Agenda => self.agenda_list().get(self.sel).map(|(_, i)| self.events[*i].clone()),
            _ => self.day_events(self.cursor).get(self.sel).map(|i| self.events[*i].clone()),
        }
    }

    fn sel_count(&self) -> usize {
        match self.view {
            View::Agenda => self.agenda_list().len(),
            _ => self.day_events(self.cursor).len(),
        }
    }

    fn clamp_sel(&mut self) {
        let n = self.sel_count();
        if self.sel >= n {
            self.sel = n.saturating_sub(1);
        }
    }

    pub fn calendar(&self, id: i64) -> Option<&Calendar> {
        self.calendars.iter().find(|c| c.id == id)
    }

    /// The first day of the days on screen: when it changes, the page has been turned.
    pub fn page_start(&self) -> NaiveDate {
        let c = self.cursor;
        match self.view {
            View::Month => NaiveDate::from_ymd_opt(c.year(), c.month(), 1).unwrap_or(c),
            View::Year => NaiveDate::from_ymd_opt(c.year(), 1, 1).unwrap_or(c),
            _ => self.needed().0,
        }
    }

    /// What days are shown: the part that stands out, and the rest.
    pub fn period_title(&self) -> (String, String) {
        let c = self.cursor;
        match self.view {
            View::Month => (fmt::month_name(c.month()).to_string(), c.year().to_string()),
            View::Week => {
                let (a, b) = self.needed();
                let from = if a.month() == b.month() { a.format("%-d").to_string() } else { a.format("%-d %b").to_string() };
                (format!("{from} – {}", b.format("%-d %b")), b.year().to_string())
            }
            View::Day => (c.format("%A %-d %B").to_string(), c.year().to_string()),
            View::Agenda => ("Agenda".to_string(), format!("from {}", fmt::day_short(c))),
            View::Year => (c.year().to_string(), String::new()),
        }
    }

    pub fn syncing(&self) -> bool {
        self.sync_rx.is_some()
    }

    pub fn last_sync(&self) -> Option<&str> {
        self.last_sync.as_deref()
    }

    /// Milliseconds since the calendar opened, for what moves by itself.
    pub fn clock_ms(&self) -> u128 {
        self.started.elapsed().as_millis()
    }

    pub fn h24(&self) -> bool {
        self.status.use24h
    }

    // ---- messages --------------------------------------------------------------------------

    fn flash(&mut self, text: impl Into<String>) {
        self.say(text.into(), false);
    }

    fn fail(&mut self, e: impl std::fmt::Display) {
        self.say(e.to_string(), true);
    }

    fn say(&mut self, text: String, error: bool) {
        self.messages += 1;
        self.message = Some(Message { text, error, id: self.messages, at: Instant::now() });
    }

    // ---- the loop's housekeeping -----------------------------------------------------------

    fn tick(&mut self) {
        let got = self.sync_rx.as_ref().map(|rx| rx.try_recv());
        match got {
            Some(Ok(r)) => {
                self.sync_rx = None;
                self.sync_done(r);
            }
            Some(Err(TryRecvError::Disconnected)) => {
                self.sync_rx = None;
                self.fail("The sync stopped");
            }
            _ => {}
        }
        // The desktop app writes the same file: when it has, read everything again.
        if self.last_poll.elapsed() >= Duration::from_secs(2) {
            self.last_poll = Instant::now();
            if let Ok(v) = self.core.call("data_version", &Value::Null) {
                let version = v.get("version").and_then(Value::as_i64).unwrap_or(self.data_version);
                if version != self.data_version {
                    self.data_version = version;
                    self.reload(false);
                }
            }
        }
        if self.message.as_ref().is_some_and(|m| m.at.elapsed() > Duration::from_secs(if m.error { 10 } else { 5 })) {
            self.message = None;
        }
    }

    fn reload(&mut self, say: bool) {
        match self.core.call("reload", &Value::Null).and_then(|v| model::from_value::<Status>(v, "status")) {
            Ok(s) => {
                self.data_version = s.data_version;
                self.status = s;
                if say {
                    self.flash("Read the calendar again");
                }
            }
            Err(e) => self.fail(e),
        }
        self.changed();
    }

    fn start_sync(&mut self, account: Option<i64>) {
        if self.sync_rx.is_some() {
            self.flash("A sync is already running");
            return;
        }
        let core = Arc::clone(&self.core);
        let args = match account {
            Some(id) => json!({ "account": id }),
            None => json!({}),
        };
        let (tx, rx) = mpsc::channel();
        thread::spawn(move || {
            let _ = tx.send(core.call("sync", &args));
        });
        self.sync_rx = Some(rx);
        // The foot of the screen says so while it runs.
        self.message = None;
    }

    fn sync_done(&mut self, r: Result<Value>) {
        self.last_sync = Some(fmt::hm(Local::now().naive_local(), self.h24()));
        let runs: Vec<SyncRun> = match r.and_then(|v| model::from_value(v.get("runs").cloned().unwrap_or(Value::Null), "sync runs")) {
            Ok(runs) => runs,
            Err(e) => {
                self.fail(format!("Sync failed: {e}"));
                return;
            }
        };
        self.changed();
        if let Mode::Accounts(a) = &mut self.mode {
            if let Ok(list) = self.core.call("accounts", &Value::Null).and_then(|v| model::from_value::<Vec<Account>>(v, "accounts")) {
                a.list = list;
            }
        }
        if runs.is_empty() {
            self.flash("No accounts to sync");
            return;
        }
        let failed: Vec<&SyncRun> = runs.iter().filter(|r| !r.ok).collect();
        if let Some(f) = failed.first() {
            self.fail(format!("Sync: {} of {} failed: {}", failed.len(), runs.len(), f.message.clone().unwrap_or_default()));
        } else {
            let (a, u, d) = runs.iter().fold((0, 0, 0), |(a, u, d), r| (a + r.added, u + r.updated, d + r.removed));
            if a + u + d == 0 {
                self.flash("Synced: up to date");
            } else {
                self.flash(format!("Synced: {a} added, {u} changed, {d} removed"));
            }
        }
    }

    // ---- keys ------------------------------------------------------------------------------

    fn on_key(&mut self, k: KeyEvent) {
        if k.modifiers.contains(KeyModifiers::CONTROL) && k.code == KeyCode::Char('c') {
            self.quit = true;
            return;
        }
        if k.modifiers.contains(KeyModifiers::CONTROL) && k.code == KeyCode::Char('p') && matches!(self.mode, Mode::Normal) {
            self.act(Action::Palette);
            return;
        }
        let mode = std::mem::replace(&mut self.mode, Mode::Normal);
        let next = match mode {
            Mode::Normal => {
                if !self.pane_key(k) {
                    self.normal_key(k);
                }
                return;
            }
            Mode::Help(scroll) => match k.code {
                KeyCode::Char('j') | KeyCode::Down => Mode::Help(Cell::new(scroll.get().saturating_add(1))),
                KeyCode::Char('k') | KeyCode::Up => Mode::Help(Cell::new(scroll.get().saturating_sub(1))),
                _ => Mode::Normal,
            },
            Mode::Palette(p) => self.palette_key(p, k),
            Mode::Themes(t) => self.themes_key(t, k),
            Mode::Clock => Mode::Normal,
            Mode::Qr(q) => match (k.code, q.back) {
                (KeyCode::Esc | KeyCode::Char('q') | KeyCode::Char('Q'), Some(d)) => Mode::Detail(*d),
                _ => Mode::Normal,
            },
            Mode::Detail(d) => self.detail_key(d, k),
            Mode::Editor(e) => self.editor_key(e, k),
            Mode::QuickAdd(q) => self.quick_key(q, k),
            Mode::Search(s) => self.search_key(s, k),
            Mode::Scope(p) => self.scope_key(p, k),
            Mode::Confirm(c) => self.confirm_key(c, k),
            Mode::Accounts(a) => self.accounts_key(a, k),
        };
        self.mode = next;
    }

    fn normal_key(&mut self, k: KeyEvent) {
        match k.code {
            KeyCode::Char('h') | KeyCode::Left => self.move_days(-1),
            KeyCode::Char('l') | KeyCode::Right => self.move_days(1),
            KeyCode::Char('j') | KeyCode::Down => self.down(1),
            KeyCode::Char('k') | KeyCode::Up => self.down(-1),
            KeyCode::Char('J') => self.cycle(1),
            KeyCode::Char('K') => self.cycle(-1),
            KeyCode::Char('H') | KeyCode::PageUp => self.page(-1),
            KeyCode::Char('L') | KeyCode::PageDown => self.page(1),
            KeyCode::Tab => self.set_view(self.view.step(1)),
            KeyCode::BackTab => self.set_view(self.view.step(-1)),
            KeyCode::Enter => match self.selected() {
                Some(i) => self.mode = self.open_detail(i),
                None if matches!(self.view, View::Month | View::Year | View::Week) => self.set_view(View::Day),
                None => {}
            },
            KeyCode::Delete => self.act(Action::Delete),
            KeyCode::Esc => self.message = None,
            _ if k.modifiers.intersects(KeyModifiers::CONTROL | KeyModifiers::ALT) => {}
            code => {
                if let Some(a) = commands::by_key(code) {
                    self.act(a);
                }
            }
        }
    }

    /// Does what a key or the command palette asks, from the calendar itself.
    fn act(&mut self, a: Action) {
        match a {
            Action::Quit => self.quit = true,
            Action::Help => self.mode = Mode::Help(Cell::new(0)),
            Action::Palette => self.mode = Mode::Palette(Palette { input: Input::default(), found: commands::find(""), sel: 0 }),
            Action::View(v) => self.set_view(v),
            Action::Today => {
                self.cursor = self.today();
                self.sel = 0;
                self.agenda_top.set(0);
                self.show_now();
            }
            Action::New => self.mode = self.new_editor(false),
            Action::QuickAdd => self.mode = Mode::QuickAdd(QuickAdd { input: Input::default(), parsed: None, error: None, task: false }),
            Action::Search => self.mode = Mode::Search(Search { input: Input::default(), results: Vec::new(), sel: 0, error: None }),
            Action::Undo => self.undo(),
            Action::Sync => self.start_sync(None),
            Action::Accounts => self.mode = self.open_accounts(),
            Action::Tasks => self.toggle_pane(true),
            Action::Calendars => self.toggle_pane(false),
            Action::Reload => self.reload(true),
            Action::Clock => self.mode = Mode::Clock,
            Action::Themes => {
                let list = theme::all();
                let sel = list.iter().position(|(k, _)| *k == self.theme_key).unwrap_or(0);
                self.mode = Mode::Themes(Themes { list, sel, before: self.theme_key.clone() });
            }
            Action::Sidebar => {
                self.sidebar = !self.sidebar;
                let on = if self.sidebar { "on" } else { "off" };
                self.save_setting("tui_sidebar", on);
            }
            Action::Motion => {
                self.motion = !self.motion;
                let on = if self.motion { "on" } else { "off" };
                self.flash(format!("Animations are {on}"));
                self.save_setting("tui_motion", on);
            }
            Action::Icons => {
                self.icons.nerd = !self.icons.nerd;
                self.flash(if self.icons.nerd { "Nerd Font icons are on. If you see boxes, press i again" } else { "Nerd Font icons are off" });
                let key = self.icons.key();
                self.save_setting("tui_icons", key);
            }
            Action::Edit | Action::Delete | Action::Duplicate | Action::Tick | Action::Copy | Action::Qr => match self.selected() {
                Some(i) => self.act_on(a, i),
                None => self.flash("Choose an event first"),
            },
        }
    }

    fn act_on(&mut self, a: Action, i: Instance) {
        match a {
            Action::Edit => self.mode = self.edit_instance(&i),
            Action::Delete => self.mode = self.start_delete(&i),
            Action::Duplicate => self.duplicate(i.master),
            Action::Tick if i.task => self.toggle_task(i.item),
            Action::Tick => self.flash("Only tasks can be ticked off"),
            Action::Copy | Action::Qr => {
                let Mode::Detail(d) = self.open_detail(i) else { return };
                match (&d.item, a) {
                    (None, _) => self.fail(d.error.unwrap_or_default()),
                    (Some(item), Action::Copy) => {
                        let item = item.clone();
                        self.copy(&item);
                    }
                    (Some(item), _) => {
                        if let Some(q) = self.qr(&item.clone()) {
                            self.mode = Mode::Qr(q);
                        }
                    }
                }
            }
            _ => {}
        }
    }

    /// Sends the event's text to the clipboard through the terminal, which works over SSH too.
    /// The terminal does not say whether it took it.
    fn copy(&mut self, d: &ItemDetail) {
        match execute!(io::stdout(), CopyToClipboard::to_clipboard_from(share::text(d, self.h24()))) {
            Ok(()) => self.flash("Sent to the clipboard (some terminals have this turned off)"),
            Err(e) => self.fail(e),
        }
    }

    fn qr(&mut self, d: &ItemDetail) -> Option<Qr> {
        if d.task {
            self.flash("Phones only take events from a QR code, not tasks");
            return None;
        }
        let Some(data) = share::vevent(d) else {
            self.fail("This event has no time to share");
            return None;
        };
        Some(Qr { title: d.title.clone(), when: fmt::when(d.all_day, &d.start, &d.end, self.h24()), data, back: None })
    }

    fn palette_key(&mut self, mut p: Palette, k: KeyEvent) -> Mode {
        let ctrl = k.modifiers.contains(KeyModifiers::CONTROL);
        match k.code {
            KeyCode::Esc => return Mode::Normal,
            KeyCode::Down => p.sel = (p.sel + 1).min(p.found.len().saturating_sub(1)),
            KeyCode::Up => p.sel = p.sel.saturating_sub(1),
            KeyCode::Char('n') if ctrl => p.sel = (p.sel + 1).min(p.found.len().saturating_sub(1)),
            KeyCode::Char('p') if ctrl => p.sel = p.sel.saturating_sub(1),
            KeyCode::Enter => {
                if let Some((i, _)) = p.found.get(p.sel) {
                    self.act(commands::COMMANDS[*i].action);
                    return std::mem::replace(&mut self.mode, Mode::Normal);
                }
            }
            _ => {
                if p.input.key(k) {
                    p.found = commands::find(&p.input.text);
                    p.sel = 0;
                }
            }
        }
        Mode::Palette(p)
    }

    fn themes_key(&mut self, mut t: Themes, k: KeyEvent) -> Mode {
        match k.code {
            KeyCode::Esc | KeyCode::Char('q') | KeyCode::Char('p') => {
                self.theme_key = t.before;
                self.use_theme();
                return Mode::Normal;
            }
            KeyCode::Enter => {
                let key = self.theme_key.clone();
                self.save_setting("tui_theme", &key);
                return Mode::Normal;
            }
            KeyCode::Char('j') | KeyCode::Down => t.sel = (t.sel + 1).min(t.list.len() - 1),
            KeyCode::Char('k') | KeyCode::Up => t.sel = t.sel.saturating_sub(1),
            _ => {}
        }
        self.show_theme(&t);
        Mode::Themes(t)
    }

    fn show_theme(&mut self, t: &Themes) {
        self.theme_key = t.list[t.sel].0.clone();
        self.use_theme();
    }

    fn move_days(&mut self, n: i64) {
        self.cursor = fmt::add_days(self.cursor, n);
        self.sel = 0;
        self.agenda_top.set(0);
    }

    fn down(&mut self, n: i32) {
        match self.view {
            View::Month | View::Year => self.move_days(7 * n as i64),
            View::Week | View::Day => self.cycle(n),
            View::Agenda => {
                let count = self.agenda_list().len();
                if count > 0 {
                    self.sel = (self.sel as i64 + n as i64).clamp(0, count as i64 - 1) as usize;
                }
            }
        }
    }

    /// The next or previous event of the selected day.
    fn cycle(&mut self, n: i32) {
        let count = self.sel_count();
        if count == 0 {
            return;
        }
        self.sel = (self.sel as i64 + n as i64).rem_euclid(count as i64) as usize;
        self.reveal_selected();
    }

    fn page(&mut self, n: i32) {
        self.cursor = match self.view {
            View::Month => fmt::add_months(self.cursor, n),
            View::Week | View::Agenda => fmt::add_days(self.cursor, 7 * n as i64),
            View::Day => fmt::add_days(self.cursor, n as i64),
            View::Year => fmt::add_months(self.cursor, 12 * n),
        };
        self.sel = 0;
        self.agenda_top.set(0);
    }

    fn set_view(&mut self, v: View) {
        self.view = v;
        self.sel = 0;
        self.agenda_top.set(0);
        if matches!(v, View::Week | View::Day) {
            self.show_now();
        }
    }

    /// Scrolls the time grid to an hour before now (or the day's first event).
    fn show_now(&mut self) {
        self.ensure_loaded();
        let first = self.day_events(self.cursor).into_iter().map(|i| &self.events[i]).find(|e| !e.all_day && e.first == self.cursor).map(|e| e.s.hour());
        let hour = if self.cursor == self.today() { Local::now().hour() } else { first.unwrap_or(8) };
        self.set_grid_top(hour.saturating_sub(1));
    }

    fn set_grid_top(&self, hour: u32) {
        let room = self.grid_hours.get().clamp(1, 24);
        self.grid_top.set(hour.min(24 - room));
    }

    /// Keeps the selected event of the week and day grids on screen.
    fn reveal_selected(&mut self) {
        if !matches!(self.view, View::Week | View::Day) {
            return;
        }
        if let Some(e) = self.selected() {
            if e.all_day || e.first != self.cursor {
                return;
            }
            let (top, room) = (self.grid_top.get(), self.grid_hours.get().max(1));
            let h = e.s.hour();
            if h < top || h >= top + room {
                self.set_grid_top(h.saturating_sub(1));
            }
        }
    }

    /// A pane's own keys; false for any other key, which the calendar takes.
    fn pane_key(&mut self, k: KeyEvent) -> bool {
        let Some(mut pane) = self.pane.take() else { return false };
        let mut handled = true;
        match &mut pane {
            Pane::Tasks { sel, show_done } => {
                let n = self.tasks.len();
                match k.code {
                    KeyCode::Char('j') | KeyCode::Down => *sel = (*sel + 1).min(n.saturating_sub(1)),
                    KeyCode::Char('k') | KeyCode::Up => *sel = sel.saturating_sub(1),
                    KeyCode::Char(' ') | KeyCode::Enter | KeyCode::Char('x') => {
                        if let Some(t) = self.tasks.get(*sel) {
                            let id = t.id;
                            self.pane = Some(pane);
                            self.toggle_task(id);
                            return true;
                        }
                    }
                    KeyCode::Char('n') => {
                        self.mode = Mode::QuickAdd(QuickAdd { input: Input::default(), parsed: None, error: None, task: true });
                    }
                    KeyCode::Char('D') => {
                        *show_done = !*show_done;
                        *sel = 0;
                        self.pane = Some(pane);
                        self.refresh_tasks();
                        return true;
                    }
                    KeyCode::Esc | KeyCode::Char('T') => {
                        return true;
                    }
                    _ => handled = false,
                }
            }
            Pane::Calendars { sel } => {
                let n = self.calendars.len();
                match k.code {
                    KeyCode::Char('j') | KeyCode::Down => *sel = (*sel + 1).min(n.saturating_sub(1)),
                    KeyCode::Char('k') | KeyCode::Up => *sel = sel.saturating_sub(1),
                    KeyCode::Char(' ') | KeyCode::Enter => {
                        if let Some(c) = self.calendars.get(*sel) {
                            let (id, visible) = (c.id, c.visible);
                            self.pane = Some(pane);
                            self.set_visible(id, !visible);
                            return true;
                        }
                    }
                    KeyCode::Esc | KeyCode::Char('c') => {
                        return true;
                    }
                    _ => handled = false,
                }
            }
        }
        self.pane = Some(pane);
        handled
    }

    fn toggle_pane(&mut self, tasks: bool) {
        let open_tasks = matches!(self.pane, Some(Pane::Tasks { .. }));
        let open_cals = matches!(self.pane, Some(Pane::Calendars { .. }));
        if (tasks && open_tasks) || (!tasks && open_cals) {
            self.pane = None;
        } else if tasks {
            self.pane = Some(Pane::Tasks { sel: 0, show_done: false });
            self.refresh_tasks();
        } else {
            self.pane = Some(Pane::Calendars { sel: 0 });
            self.refresh_calendars();
        }
    }

    fn detail_key(&mut self, mut d: Detail, k: KeyEvent) -> Mode {
        match k.code {
            KeyCode::Esc | KeyCode::Char('q') => {
                if d.history.is_some() {
                    d.history = None;
                    Mode::Detail(d)
                } else {
                    Mode::Normal
                }
            }
            KeyCode::Char('e') | KeyCode::Enter => self.edit_instance(&d.inst),
            KeyCode::Char('d') | KeyCode::Delete => self.start_delete(&d.inst),
            KeyCode::Char('y') => {
                self.duplicate(d.inst.master);
                Mode::Normal
            }
            KeyCode::Char('x') if d.inst.task => {
                self.toggle_task(d.inst.item);
                Mode::Normal
            }
            KeyCode::Char('j') | KeyCode::Down => {
                d.scroll.set(d.scroll.get().saturating_add(1));
                Mode::Detail(d)
            }
            KeyCode::Char('k') | KeyCode::Up => {
                d.scroll.set(d.scroll.get().saturating_sub(1));
                Mode::Detail(d)
            }
            KeyCode::Char('Y') => {
                if let Some(item) = d.item.clone() {
                    self.copy(&item);
                }
                Mode::Detail(d)
            }
            KeyCode::Char('Q') => match d.item.clone().and_then(|item| self.qr(&item)) {
                Some(q) => Mode::Qr(Qr { back: Some(Box::new(d)), ..q }),
                None => Mode::Detail(d),
            },
            KeyCode::Char('h') => {
                d.scroll.set(0);
                if d.history.is_some() {
                    d.history = None;
                } else {
                    let args = json!({ "master": d.inst.master });
                    match self.core.call("history", &args).and_then(|v| model::from_value::<Vec<HistoryEntry>>(v, "history")) {
                        Ok(h) => d.history = Some(h),
                        Err(e) => d.error = Some(e.to_string()),
                    }
                }
                Mode::Detail(d)
            }
            _ => Mode::Detail(d),
        }
    }

    fn editor_key(&mut self, mut e: Box<Editor>, k: KeyEvent) -> Mode {
        match e.key(k) {
            EditorAction::Cancel => Mode::Normal,
            EditorAction::Save => self.save_editor(e),
            EditorAction::None => Mode::Editor(e),
        }
    }

    fn quick_key(&mut self, mut q: QuickAdd, k: KeyEvent) -> Mode {
        match k.code {
            KeyCode::Esc => Mode::Normal,
            KeyCode::Enter => {
                let text = q.input.text.trim().to_string();
                if text.is_empty() {
                    return Mode::Normal;
                }
                match self.core.call("save", &json!({ "text": text, "task": q.task })) {
                    Ok(v) => {
                        let title = q.parsed.as_ref().map(|p| p.title.clone()).unwrap_or(text);
                        self.after_save(v.get("id").and_then(Value::as_i64), &title);
                        Mode::Normal
                    }
                    Err(e) => {
                        q.error = Some(e.to_string());
                        Mode::QuickAdd(q)
                    }
                }
            }
            _ => {
                if q.input.key(k) {
                    self.reparse(&mut q);
                }
                Mode::QuickAdd(q)
            }
        }
    }

    fn reparse(&mut self, q: &mut QuickAdd) {
        if q.input.text.trim().is_empty() {
            q.parsed = None;
            q.error = None;
            return;
        }
        match self.core.call("parse", &json!({ "text": q.input.text })).and_then(|v| model::from_value::<Parsed>(v, "reading")) {
            Ok(p) => {
                q.parsed = Some(p);
                q.error = None;
            }
            Err(e) => q.error = Some(e.to_string()),
        }
    }

    fn on_paste(&mut self, s: &str) {
        let mode = std::mem::replace(&mut self.mode, Mode::Normal);
        self.mode = match mode {
            Mode::QuickAdd(mut q) => {
                q.input.insert_str(s);
                self.reparse(&mut q);
                Mode::QuickAdd(q)
            }
            Mode::Search(mut sr) => {
                sr.input.insert_str(s);
                self.run_search(&mut sr);
                Mode::Search(sr)
            }
            Mode::Editor(mut e) => {
                e.paste(s);
                Mode::Editor(e)
            }
            Mode::Palette(mut p) => {
                p.input.insert_str(s);
                p.found = commands::find(&p.input.text);
                p.sel = 0;
                Mode::Palette(p)
            }
            other => other,
        };
    }

    fn search_key(&mut self, mut s: Search, k: KeyEvent) -> Mode {
        match k.code {
            KeyCode::Esc => Mode::Normal,
            KeyCode::Down => {
                s.sel = (s.sel + 1).min(s.results.len().saturating_sub(1));
                Mode::Search(s)
            }
            KeyCode::Up => {
                s.sel = s.sel.saturating_sub(1);
                Mode::Search(s)
            }
            KeyCode::Enter => match s.results.get(s.sel).cloned() {
                Some(i) => {
                    self.cursor = i.first;
                    self.sel = 0;
                    self.open_detail(i)
                }
                None => Mode::Search(s),
            },
            _ => {
                if s.input.key(k) {
                    self.run_search(&mut s);
                }
                Mode::Search(s)
            }
        }
    }

    fn run_search(&mut self, s: &mut Search) {
        s.sel = 0;
        if s.input.text.trim().chars().count() < 2 {
            s.results.clear();
            s.error = None;
            return;
        }
        match self.core.call("search", &json!({ "query": s.input.text, "limit": 200 })).and_then(model::instances) {
            Ok(list) => {
                s.results = list;
                s.error = None;
            }
            Err(e) => s.error = Some(e.to_string()),
        }
    }

    fn scope_key(&mut self, mut p: ScopePrompt, k: KeyEvent) -> Mode {
        let pick = match k.code {
            KeyCode::Esc | KeyCode::Char('q') => return Mode::Normal,
            KeyCode::Char('j') | KeyCode::Down => {
                p.sel = (p.sel + 1).min(2);
                return Mode::Scope(p);
            }
            KeyCode::Char('k') | KeyCode::Up => {
                p.sel = p.sel.saturating_sub(1);
                return Mode::Scope(p);
            }
            KeyCode::Char('t') | KeyCode::Char('1') => 0,
            KeyCode::Char('f') | KeyCode::Char('2') => 1,
            KeyCode::Char('a') | KeyCode::Char('3') => 2,
            KeyCode::Enter => p.sel,
            _ => return Mode::Scope(p),
        };
        let scope = SCOPES[pick];
        match p.pending {
            Pending::Delete => self.do_delete(p.master, &p.occurrence, scope, &p.title),
            Pending::Edit(fields) => {
                if let Err(e) = self.do_edit(p.master, &p.occurrence, scope, fields, &p.title) {
                    self.fail(e);
                }
            }
        }
        Mode::Normal
    }

    fn confirm_key(&mut self, c: Confirm, k: KeyEvent) -> Mode {
        match k.code {
            KeyCode::Char('y') | KeyCode::Enter => {
                self.do_delete(c.master, &c.occurrence, "THIS", &c.title);
                Mode::Normal
            }
            KeyCode::Char('n') | KeyCode::Esc | KeyCode::Char('q') => Mode::Normal,
            _ => Mode::Confirm(c),
        }
    }

    fn accounts_key(&mut self, mut a: Accounts, k: KeyEvent) -> Mode {
        match k.code {
            KeyCode::Esc | KeyCode::Char('q') | KeyCode::Char('S') => Mode::Normal,
            KeyCode::Char('j') | KeyCode::Down => {
                a.sel = (a.sel + 1).min(a.list.len().saturating_sub(1));
                Mode::Accounts(a)
            }
            KeyCode::Char('k') | KeyCode::Up => {
                a.sel = a.sel.saturating_sub(1);
                Mode::Accounts(a)
            }
            KeyCode::Enter | KeyCode::Char('s') => {
                if let Some(acc) = a.list.get(a.sel) {
                    if acc.syncable {
                        let id = acc.id;
                        self.start_sync(Some(id));
                    } else {
                        self.flash("This account does not sync");
                    }
                }
                Mode::Accounts(a)
            }
            KeyCode::Char('a') => {
                self.start_sync(None);
                Mode::Accounts(a)
            }
            _ => Mode::Accounts(a),
        }
    }

    // ---- the mouse -------------------------------------------------------------------------

    fn hit_at(&self, x: u16, y: u16) -> Option<Hit> {
        self.hits.iter().rev().find(|(r, _)| x >= r.x && x < r.x + r.width && y >= r.y && y < r.y + r.height).map(|(_, h)| *h)
    }

    fn on_mouse(&mut self, m: MouseEvent) {
        match m.kind {
            MouseEventKind::Down(MouseButton::Left) => {
                let double = matches!(self.last_click, Some((t, x, y)) if t.elapsed() < Duration::from_millis(400) && x == m.column && y == m.row);
                self.last_click = Some((Instant::now(), m.column, m.row));
                self.click(m.column, m.row, double);
            }
            MouseEventKind::ScrollUp => self.scroll(-1),
            MouseEventKind::ScrollDown => self.scroll(1),
            _ => {}
        }
    }

    fn click(&mut self, x: u16, y: u16, double: bool) {
        let hit = self.hit_at(x, y);
        // A key shown on screen does what pressing it does.
        if let Some(Hit::Key(code)) = hit {
            self.on_key(KeyEvent::new(code, KeyModifiers::NONE));
            return;
        }
        let mode = std::mem::replace(&mut self.mode, Mode::Normal);
        self.mode = match (mode, hit) {
            (Mode::Normal, hit) => {
                self.click_normal(hit, double);
                return;
            }
            (Mode::Search(s), Some(Hit::Result(i))) => match s.results.get(i).cloned() {
                Some(inst) => {
                    self.cursor = inst.first;
                    self.sel = 0;
                    self.open_detail(inst)
                }
                None => Mode::Search(s),
            },
            (Mode::Palette(mut p), Some(Hit::Result(i))) => {
                p.sel = i;
                self.palette_key(p, KeyEvent::new(KeyCode::Enter, KeyModifiers::NONE))
            }
            (Mode::Themes(mut t), Some(Hit::Result(i))) if i < t.list.len() => {
                t.sel = i;
                self.show_theme(&t);
                if double {
                    self.themes_key(t, KeyEvent::new(KeyCode::Enter, KeyModifiers::NONE))
                } else {
                    Mode::Themes(t)
                }
            }
            (Mode::Accounts(mut a), Some(Hit::Result(i))) if i < a.list.len() => {
                a.sel = i;
                Mode::Accounts(a)
            }
            (Mode::Scope(mut p), Some(Hit::Result(i))) => {
                p.sel = i.min(2);
                self.scope_key(p, KeyEvent::new(KeyCode::Enter, KeyModifiers::NONE))
            }
            // Outside its card, a click closes what holds nothing typed.
            (Mode::Clock | Mode::Help(_) | Mode::Detail(_) | Mode::Palette(_) | Mode::Accounts(_), None) => Mode::Normal,
            (Mode::Qr(q), None) => q.back.map_or(Mode::Normal, |d| Mode::Detail(*d)),
            (Mode::Themes(t), None) => self.themes_key(t, KeyEvent::new(KeyCode::Esc, KeyModifiers::NONE)),
            (other, _) => other,
        };
    }

    fn click_normal(&mut self, hit: Option<Hit>, double: bool) {
        match hit {
            Some(Hit::Tab(v)) => self.set_view(v),
            Some(Hit::Day(d)) => {
                self.cursor = d;
                self.sel = 0;
                if double && self.view != View::Day {
                    self.set_view(View::Day);
                }
            }
            Some(Hit::Event(d, i)) => {
                self.cursor = d;
                self.sel = i;
                if let Some(inst) = self.selected() {
                    self.mode = self.open_detail(inst);
                }
            }
            Some(Hit::AgendaRow(i)) => {
                self.sel = i;
                if let Some(inst) = self.selected() {
                    self.mode = self.open_detail(inst);
                }
            }
            Some(Hit::Row(i)) => match &mut self.pane {
                Some(Pane::Tasks { sel, .. }) => {
                    *sel = i;
                    if double {
                        if let Some(t) = self.tasks.get(i) {
                            let id = t.id;
                            self.toggle_task(id);
                        }
                    }
                }
                Some(Pane::Calendars { sel }) => {
                    *sel = i;
                    self.flip_calendar(i);
                }
                None => {}
            },
            Some(Hit::Calendar(i)) => self.flip_calendar(i),
            Some(Hit::Tasks) => {
                if !matches!(self.pane, Some(Pane::Tasks { .. })) {
                    self.toggle_pane(true);
                }
            }
            _ => {}
        }
    }

    fn flip_calendar(&mut self, i: usize) {
        if let Some(c) = self.calendars.get(i) {
            let (id, visible) = (c.id, c.visible);
            self.set_visible(id, !visible);
        }
    }

    fn scroll(&mut self, n: i32) {
        if matches!(self.mode, Mode::Help(_) | Mode::Detail(_) | Mode::Palette(_) | Mode::Themes(_) | Mode::Accounts(_)) {
            self.on_key(KeyEvent::new(if n > 0 { KeyCode::Down } else { KeyCode::Up }, KeyModifiers::NONE));
            return;
        }
        match &mut self.mode {
            Mode::Search(s) => {
                s.sel = (s.sel as i64 + n as i64).clamp(0, s.results.len().saturating_sub(1) as i64) as usize;
                return;
            }
            Mode::Normal => {}
            _ => return,
        }
        match self.view {
            View::Month | View::Year => self.move_days(7 * n as i64),
            View::Week | View::Day => {
                let top = (self.grid_top.get() as i64 + n as i64).max(0) as u32;
                self.set_grid_top(top);
            }
            View::Agenda => self.down(n),
        }
    }

    // ---- what the keys do ------------------------------------------------------------------

    fn open_detail(&mut self, inst: Instance) -> Mode {
        let args = json!({ "master": inst.master, "occurrence": inst.occurrence });
        let (item, error) = match self.core.call("item", &args).and_then(|v| model::from_value::<ItemDetail>(v, "event")) {
            Ok(d) => (Some(d), None),
            Err(e) => (None, Some(e.to_string())),
        };
        Mode::Detail(Detail { inst, item, error, history: None, scroll: Cell::new(0) })
    }

    fn writable_choices(&self, task: bool) -> Vec<CalChoice> {
        self.calendars
            .iter()
            .filter(|c| c.writable && if task { c.tasks } else { c.events })
            .map(|c| CalChoice { id: c.id, title: c.title.clone(), color: c.color })
            .collect()
    }

    fn new_editor(&mut self, task: bool) -> Mode {
        let choices = self.writable_choices(task);
        if choices.is_empty() {
            self.fail("There is no calendar to add to");
            return Mode::Normal;
        }
        let hour = if self.cursor == self.today() { (Local::now().hour() + 1).min(23) } else { 9 };
        let def = self.status.default_calendar;
        let length = self.status.default_length.clamp(5, 24 * 60);
        Mode::Editor(Box::new(Editor::new_event(self.cursor, hour, length, choices, def, task, self.today(), self.h24())))
    }

    fn edit_instance(&mut self, inst: &Instance) -> Mode {
        if inst.read_only {
            self.fail("This calendar is read only");
            return Mode::Normal;
        }
        let args = json!({ "master": inst.master, "occurrence": inst.occurrence });
        match self.core.call("item", &args).and_then(|v| model::from_value::<ItemDetail>(v, "event")) {
            Ok(d) => {
                let choices = self.writable_choices(d.task);
                Mode::Editor(Box::new(Editor::edit(&d, choices, self.today(), self.h24())))
            }
            Err(e) => {
                self.fail(e);
                Mode::Normal
            }
        }
    }

    fn save_editor(&mut self, mut e: Box<Editor>) -> Mode {
        match e.build() {
            Err(msg) => {
                e.error = Some(msg);
                Mode::Editor(e)
            }
            Ok(Save::New { draft, title }) => match self.core.call("save", &draft) {
                Ok(v) => {
                    self.after_save(v.get("id").and_then(Value::as_i64), &title);
                    Mode::Normal
                }
                Err(err) => {
                    e.error = Some(err.to_string());
                    Mode::Editor(e)
                }
            },
            Ok(Save::Edit { master, occurrence, recurring, fields, title }) => {
                if recurring {
                    self.scope_prompt(Pending::Edit(fields), master, occurrence, title)
                } else {
                    match self.do_edit(master, &occurrence, "THIS", fields, &title) {
                        Ok(()) => Mode::Normal,
                        Err(err) => {
                            e.error = Some(err.to_string());
                            Mode::Editor(e)
                        }
                    }
                }
            }
        }
    }

    /// After a new event is saved: say so, and move to its day.
    fn after_save(&mut self, id: Option<i64>, title: &str) {
        self.changed();
        let shown = if title.is_empty() { "(no title)" } else { title };
        let mut text = format!("Added “{shown}”");
        if let Some(id) = id {
            if let Ok(d) = self.core.call("item", &json!({ "id": id })).and_then(|v| model::from_value::<ItemDetail>(v, "event")) {
                if let Some(s) = model::parse_wall(&d.start) {
                    self.cursor = s.date();
                    self.sel = 0;
                    text.push_str(&format!(" on {}", fmt::day_short(s.date())));
                    if !d.all_day {
                        text.push_str(&format!(" at {}", fmt::hm(s, self.h24())));
                    }
                }
            }
        }
        text.push_str(" · u to undo");
        self.flash(text);
    }

    fn scope_prompt(&mut self, pending: Pending, master: i64, occurrence: String, title: String) -> Mode {
        let method = match pending {
            Pending::Delete => "preview_delete",
            Pending::Edit(_) => "preview_edit",
        };
        let previews = SCOPES
            .iter()
            .map(|scope| {
                let mut args = json!({ "master": master, "occurrence": occurrence, "scope": scope });
                if let Pending::Edit(fields) = &pending {
                    args["fields"] = fields.clone();
                }
                self.core.call(method, &args).ok().and_then(|v| model::from_value::<Preview>(v, "preview").ok())
            })
            .collect();
        Mode::Scope(ScopePrompt { pending, master, occurrence, title, sel: 0, previews })
    }

    fn start_delete(&mut self, inst: &Instance) -> Mode {
        if inst.read_only {
            self.fail("This calendar is read only");
            return Mode::Normal;
        }
        let title = if inst.title.is_empty() { "(no title)".to_string() } else { inst.title.clone() };
        if inst.recurring {
            self.scope_prompt(Pending::Delete, inst.master, inst.occurrence.clone(), title)
        } else {
            Mode::Confirm(Confirm { text: format!("Delete “{title}”?"), master: inst.master, occurrence: inst.occurrence.clone(), title })
        }
    }

    fn do_delete(&mut self, master: i64, occurrence: &str, scope: &str, title: &str) {
        match self.core.call("delete", &json!({ "master": master, "occurrence": occurrence, "scope": scope })) {
            Ok(_) => {
                self.changed();
                self.clamp_sel();
                self.flash(format!("Deleted “{title}” · u to undo"));
            }
            Err(e) => self.fail(e),
        }
    }

    fn do_edit(&mut self, master: i64, occurrence: &str, scope: &str, fields: Value, title: &str) -> Result<()> {
        self.core.call("edit", &json!({ "master": master, "occurrence": occurrence, "scope": scope, "fields": fields }))?;
        self.changed();
        self.flash(format!("Changed “{title}” · u to undo"));
        Ok(())
    }

    fn duplicate(&mut self, master: i64) {
        match self.core.call("duplicate", &json!({ "master": master })) {
            Ok(_) => {
                self.changed();
                self.flash("Duplicated · u to undo");
            }
            Err(e) => self.fail(e),
        }
    }

    fn undo(&mut self) {
        match self.core.call("undo", &json!({})) {
            Ok(v) => {
                let label = v.get("label").and_then(Value::as_str).unwrap_or("").to_string();
                if v.get("undone").and_then(Value::as_bool) == Some(true) {
                    self.changed();
                    self.clamp_sel();
                    self.flash(format!("Undone: {}", label.trim_start_matches("Undo: ")));
                } else {
                    self.flash("Nothing to undo");
                }
            }
            Err(e) => self.fail(e),
        }
    }

    fn toggle_task(&mut self, id: i64) {
        match self.core.call("task_toggle", &json!({ "id": id })) {
            Ok(v) => {
                self.changed();
                let done = v.get("done").and_then(Value::as_bool).unwrap_or(false);
                self.flash(if done { "Done · u to undo" } else { "Task open again · u to undo" });
            }
            Err(e) => self.fail(e),
        }
    }

    fn set_visible(&mut self, id: i64, visible: bool) {
        match self.core.call("set_visible", &json!({ "id": id, "visible": visible })) {
            Ok(v) => {
                if let Ok(list) = model::from_value::<Vec<Calendar>>(v, "calendars") {
                    self.calendars = list;
                }
                self.stale();
            }
            Err(e) => self.fail(e),
        }
    }

    fn open_accounts(&mut self) -> Mode {
        match self.core.call("accounts", &Value::Null).and_then(|v| model::from_value::<Vec<Account>>(v, "accounts")) {
            Ok(list) => Mode::Accounts(Accounts { list, sel: 0 }),
            Err(e) => {
                self.fail(e);
                Mode::Normal
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use ratatui::buffer::Buffer;
    use ratatui::layout::Rect;

    const SIZES: ([u16; 11], [u16; 8]) = ([20, 30, 37, 48, 60, 79, 94, 100, 120, 140, 230], [5, 8, 12, 16, 22, 30, 42, 70]);

    fn check(app: &App, fx: &mut Fx, w: u16, h: u16) -> Hits {
        let area = Rect::new(0, 0, w, h);
        let mut buf = Buffer::empty(area);
        let mut hits = Vec::new();
        let cursor = ui::render(&mut buf, app, fx, &mut hits);
        if let Some((x, y)) = cursor {
            assert!(x < w && y < h, "the cursor is off a {w}x{h} screen: {x},{y}");
        }
        for (r, hit) in &hits {
            if *hit == Hit::Card {
                assert_eq!(r.intersection(area), *r, "a popup is off a {w}x{h} screen");
            }
        }
        // Every cell has been drawn on, and in the colours the terminal has.
        for c in &buf.content {
            let rgb = |c: ratatui::style::Color| matches!(c, ratatui::style::Color::Rgb(..));
            assert_eq!(rgb(c.bg), app.theme.truecolor, "{w}x{h}: {c:?}");
            assert!(app.theme.truecolor || !rgb(c.fg), "{w}x{h}: {c:?}");
        }
        hits
    }

    #[test]
    fn a_late_colour_reply_is_not_typed() {
        let plain = |c| KeyEvent::new(KeyCode::Char(c), KeyModifiers::NONE);
        let alt = |c| KeyEvent::new(KeyCode::Char(c), KeyModifiers::ALT);
        let bell = KeyEvent::new(KeyCode::Char('g'), KeyModifiers::CONTROL);
        let t = Instant::now();
        let mut late = LateReply { waiting: true, last: None };
        for end in [alt('\\'), bell] {
            assert!(late.takes(&alt(']'), t));
            assert!("11;rgb:dede/ADAD/beef".chars().all(|c| late.takes(&plain(c), t)));
            assert!(late.takes(&end, t));
            assert!(!late.takes(&plain('d'), t), "the answer is over");
        }
        // Cut short by a key that is no part of one, or by a pause.
        assert!(late.takes(&alt(']'), t));
        assert!(!late.takes(&plain('q'), t));
        assert!(!late.takes(&plain('d'), t));
        assert!(late.takes(&alt(']'), t));
        assert!(!late.takes(&plain('d'), t + Duration::from_millis(150)));
        // A terminal that has answered has nothing more to say.
        let mut done = LateReply::default();
        assert!(!done.takes(&alt(']'), t));
        assert!(!done.takes(&plain('d'), t));
    }

    /// One test, for the core keeps one store.
    #[test]
    fn every_screen_draws_at_every_size() {
        let dir = std::env::temp_dir().join(format!("wmcal-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let (core, status) = Core::open(dir.to_str().unwrap()).unwrap();
        let mut app = App::new(Arc::new(core), model::from_value(status, "status").unwrap());
        app.refresh_calendars();
        app.refresh_tasks();

        // Something to show, long enough to be in the way.
        for text in ["A meeting about the meeting we had about meetings today at 1pm 日本語のタイトル", "Lunch today at 1pm", "x today at 1pm"] {
            app.core.call("save", &json!({ "text": text })).unwrap();
        }
        app.changed();
        app.ensure_loaded();
        let inst = app.events.iter().find(|e| e.title.starts_with("Lunch")).cloned().expect("what was saved is there");
        let long: ItemDetail = serde_json::from_value(json!({
            "id": 1, "master": 1, "uid": "u", "calendar": 1, "title": "Long", "allDay": false, "start": "2026-11-27T13:00", "end": "2026-11-27T14:00",
            "occurrence": "2026-11-27T13:00", "location": "A very long street name indeed, ".repeat(6), "notes": "Line\n\n".repeat(60), "zone": "Europe/Lisbon",
            "attendees": (0..30).map(|i| json!({ "email": format!("somebody.with.a.long.name.{i}@example.com") })).collect::<Vec<_>>()
        }))
        .unwrap();

        type Open = fn(&mut App, &Instance, &ItemDetail) -> Mode;
        let modes: [Open; 14] = [
            |_, _, _| Mode::Normal,
            |_, _, _| Mode::Clock,
            |_, _, _| Mode::Help(Cell::new(900)),
            |a, i, _| a.open_detail(i.clone()),
            |_, i, l| Mode::Detail(Detail { inst: i.clone(), item: Some(l.clone()), error: None, history: Some(Vec::new()), scroll: Cell::new(9999) }),
            |a, _, _| a.new_editor(false),
            |a, i, _| a.edit_instance(i),
            |_, _, _| Mode::QuickAdd(QuickAdd { input: Input::new(&"word ".repeat(40)), parsed: None, error: None, task: true }),
            |_, i, _| Mode::Search(Search { input: Input::new("lunch"), results: vec![i.clone(); 70], sel: 69, error: None }),
            |a, i, _| a.scope_prompt(Pending::Delete, i.master, i.occurrence.clone(), i.title.clone()),
            |a, i, _| a.start_delete(i),
            |a, _, _| a.open_accounts(),
            |_, _, _| Mode::Palette(Palette { input: Input::default(), found: commands::find(""), sel: 25 }),
            |a, _, l| a.qr(l).map_or(Mode::Normal, Mode::Qr),
        ];
        for (key, light, nerd, true_color) in [("auto", false, true, true), ("auto", true, false, false), ("dracula", false, true, false)] {
            app.theme = Theme::named(key, light, true_color);
            app.icons = Icons { nerd };
            for view in View::ALL {
                app.set_view(view);
                for pane in [None, Some(true), Some(false)] {
                    app.pane = pane.map(|tasks| if tasks { Pane::Tasks { sel: 3, show_done: true } } else { Pane::Calendars { sel: 2 } });
                    app.ensure_loaded();
                    // What opens over the page is the same over any of them.
                    let opened = if view == View::Week && pane.is_none() { modes.len() } else { 1 };
                    for open in modes.into_iter().take(opened) {
                        app.mode = open(&mut app, &inst, &long);
                        for w in SIZES.0 {
                            for h in SIZES.1 {
                                check(&app, &mut Fx::default(), w, h);
                            }
                        }
                    }
                }
            }
        }

        // Keys and clicks at random, on a screen that changes size, with everything moving.
        app.mode = Mode::Normal;
        app.pane = None;
        let mut seed = 0x2545F4914F6CDD1Du64;
        let mut next = |n: usize| {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            (seed % n as u64) as usize
        };
        let special = [
            KeyCode::Enter, KeyCode::Esc, KeyCode::Tab, KeyCode::BackTab, KeyCode::Up, KeyCode::Down, KeyCode::Left, KeyCode::Right,
            KeyCode::PageUp, KeyCode::PageDown, KeyCode::Backspace, KeyCode::Delete, KeyCode::Home, KeyCode::End, KeyCode::F(2),
        ];
        // Not Y, which writes to the terminal.
        let chars: Vec<char> = (' '..='~').filter(|c| *c != 'Y').chain("é日🎂".chars()).collect();
        let mut fx = Fx::default();
        for _ in 0..6000 {
            let (w, h) = (SIZES.0[next(11)], SIZES.1[next(8)]);
            app.ensure_loaded();
            app.hits = check(&app, &mut fx, w, h);
            match next(10) {
                0..=4 => app.on_key(KeyEvent::new(special[next(special.len())], KeyModifiers::NONE)),
                5..=7 => app.on_key(KeyEvent::new(KeyCode::Char(chars[next(chars.len())]), KeyModifiers::NONE)),
                8 => {
                    if !app.hits.is_empty() {
                        let (r, hit) = app.hits[next(app.hits.len())];
                        if hit != Hit::Key(KeyCode::Char('Y')) {
                            app.click(r.x, r.y, next(2) == 0);
                        }
                    }
                }
                _ => match next(3) {
                    0 => app.on_paste("pasted\r\ntext\tand more\u{7}"),
                    n => app.scroll(n as i32 * 2 - 3),
                },
            }
            app.quit = false;
            app.ensure_loaded();
            app.tick();
        }
        drop(app);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
