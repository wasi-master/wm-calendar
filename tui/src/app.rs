//! The full-screen calendar: its state, the keys and the mouse, and what each does through the
//! core. Drawing is in ui/.

use std::cell::Cell;
use std::io::{self, Stdout};
use std::sync::mpsc::{self, Receiver, TryRecvError};
use std::sync::Arc;
use std::thread;
use std::time::{Duration, Instant};

use anyhow::Result;
use chrono::{Datelike, Local, NaiveDate, Timelike};
use crossterm::event::{
    self, DisableBracketedPaste, DisableMouseCapture, EnableBracketedPaste, EnableMouseCapture, Event, KeyCode, KeyEvent, KeyEventKind, KeyModifiers, MouseButton, MouseEvent,
    MouseEventKind,
};
use crossterm::execute;
use crossterm::terminal::{disable_raw_mode, enable_raw_mode, EnterAlternateScreen, LeaveAlternateScreen};
use ratatui::backend::CrosstermBackend;
use ratatui::Terminal;
use serde_json::{json, Value};

use crate::ffi::Core;
use crate::fmt;
use crate::model::{self, Account, Calendar, Digest, HistoryEntry, Instance, ItemDetail, Parsed, Preview, Status, SyncRun, Task};
use crate::ui::editor::{CalChoice, Editor, EditorAction, Save};
use crate::ui::input::Input;
use crate::ui::{self, Hit, Hits, Theme};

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

    pub fn key(self) -> char {
        (b'1' + self.index() as u8) as char
    }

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
    Help,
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
    pub view: View,
    pub cursor: NaiveDate,
    /// The selected event: its place in the cursor day's list, or in the agenda.
    pub sel: usize,
    pub calendars: Vec<Calendar>,
    pub events: Vec<Instance>,
    loaded: Option<(NaiveDate, NaiveDate)>,
    pub digests: Vec<Digest>,
    digest_year: Option<i32>,
    pub tasks: Vec<Task>,
    pub mode: Mode,
    pub pane: Option<Pane>,
    pub message: Option<Message>,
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
    enable_raw_mode()?;
    let mut stdout = io::stdout();
    if let Err(e) = execute!(stdout, EnterAlternateScreen, EnableMouseCapture, EnableBracketedPaste) {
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
        terminal.clear()?;
        let mut app = App::new(Arc::new(core), status);
        app.main_loop(&mut terminal)
    })();
    restore();
    result
}

fn restore() {
    let _ = disable_raw_mode();
    let _ = execute!(io::stdout(), DisableBracketedPaste, DisableMouseCapture, LeaveAlternateScreen, crossterm::cursor::Show);
}

impl App {
    fn new(core: Arc<Core>, status: Status) -> App {
        let today = Local::now().date_naive();
        let now_hour = Local::now().hour();
        App {
            core,
            data_version: status.data_version,
            status,
            theme: Theme::detect(),
            view: View::Month,
            cursor: today,
            sel: 0,
            calendars: Vec::new(),
            events: Vec::new(),
            loaded: None,
            digests: Vec::new(),
            digest_year: None,
            tasks: Vec::new(),
            mode: Mode::Normal,
            pane: None,
            message: None,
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

    fn main_loop(&mut self, terminal: &mut Terminal<CrosstermBackend<Stdout>>) -> Result<()> {
        self.refresh_calendars();
        let view = self.load_setting("tui_view");
        if let Some(v) = View::ALL.iter().find(|v| Some(v.name()) == view.as_deref()) {
            self.view = *v;
        }
        while !self.quit {
            self.ensure_loaded();
            let mut hits = Vec::new();
            terminal.draw(|f| ui::draw(f, &*self, &mut hits))?;
            self.hits = hits;
            if event::poll(Duration::from_millis(250))? {
                match event::read()? {
                    Event::Key(k) if k.kind != KeyEventKind::Release => self.on_key(k),
                    Event::Mouse(m) => self.on_mouse(m),
                    Event::Paste(s) => self.on_paste(&s),
                    _ => {}
                }
            }
            self.tick();
        }
        let _ = self.core.call("settings_set", &json!({ "values": { "tui_view": self.view.name() } }));
        Ok(())
    }

    // ---- reading ---------------------------------------------------------------------------

    pub fn today(&self) -> NaiveDate {
        Local::now().date_naive()
    }

    fn load_setting(&self, key: &str) -> Option<String> {
        let v = self.core.call("settings_get", &Value::Null).ok()?;
        v.get("values")?.get(key)?.as_str().map(str::to_string)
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

    fn ensure_loaded(&mut self) {
        let want = self.needed();
        let covered = matches!(self.loaded, Some((a, b)) if a <= want.0 && want.1 <= b);
        if !covered {
            let args = json!({ "from": model::day_text(want.0), "to": model::day_text(want.1) });
            match self.core.call("instances", &args).and_then(model::instances) {
                Ok(list) => self.events = list,
                Err(e) => {
                    self.events.clear();
                    self.fail(e);
                }
            }
            self.loaded = Some(want);
            self.clamp_sel();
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

    /// After any change: everything is read again before the next frame.
    fn changed(&mut self) {
        self.loaded = None;
        self.digest_year = None;
        self.refresh_calendars();
        if matches!(self.pane, Some(Pane::Tasks { .. })) {
            self.refresh_tasks();
        }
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

    pub fn period_title(&self) -> String {
        let c = self.cursor;
        match self.view {
            View::Month => format!("{} {}", fmt::month_name(c.month()), c.year()),
            View::Week => {
                let (a, b) = self.needed();
                format!("{} – {}", a.format("%-d %b"), b.format("%-d %b %Y"))
            }
            View::Day => c.format("%A %-d %B %Y").to_string(),
            View::Agenda => format!("From {}", fmt::day_long(c)),
            View::Year => c.year().to_string(),
        }
    }

    pub fn hint(&self) -> String {
        "? help · a quick add · n new · / search · T tasks · c calendars · s sync · q quit".to_string()
    }

    pub fn sync_label(&self) -> String {
        if self.sync_rx.is_some() {
            "syncing…".to_string()
        } else if let Some(at) = &self.last_sync {
            format!("synced {at}")
        } else {
            String::new()
        }
    }

    pub fn h24(&self) -> bool {
        self.status.use24h
    }

    // ---- messages --------------------------------------------------------------------------

    fn flash(&mut self, text: impl Into<String>) {
        self.message = Some(Message { text: text.into(), error: false, at: Instant::now() });
    }

    fn fail(&mut self, e: impl std::fmt::Display) {
        self.message = Some(Message { text: e.to_string(), error: true, at: Instant::now() });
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
        self.flash("Syncing…");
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
        let mode = std::mem::replace(&mut self.mode, Mode::Normal);
        let next = match mode {
            Mode::Normal => {
                if !self.pane_key(k) {
                    self.normal_key(k);
                }
                return;
            }
            Mode::Help => Mode::Normal,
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
            KeyCode::Char('q') => self.quit = true,
            KeyCode::Char('?') => self.mode = Mode::Help,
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
            KeyCode::Char(c @ '1'..='5') => self.set_view(View::ALL[(c as u8 - b'1') as usize]),
            KeyCode::Char('t') => {
                self.cursor = self.today();
                self.sel = 0;
                self.show_now();
            }
            KeyCode::Char('n') => self.mode = self.new_editor(false),
            KeyCode::Char('a') => self.mode = Mode::QuickAdd(QuickAdd { input: Input::default(), parsed: None, error: None, task: false }),
            KeyCode::Char('/') => self.mode = Mode::Search(Search { input: Input::default(), results: Vec::new(), sel: 0, error: None }),
            KeyCode::Enter => match self.selected() {
                Some(i) => self.mode = self.open_detail(i),
                None if matches!(self.view, View::Month | View::Year | View::Week) => self.set_view(View::Day),
                None => {}
            },
            KeyCode::Char('e') => {
                if let Some(i) = self.selected() {
                    self.mode = self.edit_instance(&i);
                }
            }
            KeyCode::Char('d') | KeyCode::Delete => {
                if let Some(i) = self.selected() {
                    self.mode = self.start_delete(&i);
                }
            }
            KeyCode::Char('x') => match self.selected() {
                Some(i) if i.task => self.toggle_task(i.item),
                _ => {}
            },
            KeyCode::Char('y') => {
                if let Some(i) = self.selected() {
                    self.duplicate(i.master);
                }
            }
            KeyCode::Char('u') => self.undo(),
            KeyCode::Char('s') => self.start_sync(None),
            KeyCode::Char('S') => self.mode = self.open_accounts(),
            KeyCode::Char('T') => self.toggle_pane(true),
            KeyCode::Char('c') => self.toggle_pane(false),
            KeyCode::Char('r') => self.reload(true),
            KeyCode::Esc => self.message = None,
            _ => {}
        }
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
            KeyCode::Char('h') => {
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
        let mode = std::mem::replace(&mut self.mode, Mode::Normal);
        self.mode = match mode {
            Mode::Normal => {
                self.click_normal(hit, double);
                return;
            }
            Mode::Search(s) => match hit {
                Some(Hit::Result(i)) => match s.results.get(i).cloned() {
                    Some(inst) => {
                        self.cursor = inst.first;
                        self.sel = 0;
                        self.open_detail(inst)
                    }
                    None => Mode::Search(s),
                },
                _ => Mode::Search(s),
            },
            // A click closes what only shows something.
            Mode::Help => Mode::Normal,
            Mode::Detail(d) => {
                if hit.is_none() {
                    Mode::Detail(d)
                } else {
                    Mode::Normal
                }
            }
            other => other,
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
                    if let Some(c) = self.calendars.get(i) {
                        let (id, visible) = (c.id, c.visible);
                        self.set_visible(id, !visible);
                    }
                }
                None => {}
            },
            _ => {}
        }
    }

    fn scroll(&mut self, n: i32) {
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
        Mode::Detail(Detail { inst, item, error, history: None })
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
        Mode::Editor(Box::new(Editor::new_event(self.cursor, hour, length, choices, def, task)))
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
                Mode::Editor(Box::new(Editor::edit(&d, choices)))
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
                self.loaded = None;
                self.digest_year = None;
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
