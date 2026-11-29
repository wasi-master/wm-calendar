//! Events that run over days, as bars across a row of days: which columns each takes, and in
//! which lane, so a bar stays on one line from its first day to its last.

use chrono::NaiveDate;

use crate::app::App;
use crate::fmt;
use crate::model::Instance;
use crate::ui::kit::lanes;

pub struct Span {
    /// Its place in `app.events`.
    pub event: usize,
    /// The first and last column, both included.
    pub from: usize,
    pub to: usize,
    pub lane: usize,
    /// It goes on past the row's ends.
    pub before: bool,
    pub after: bool,
}

/// Whether an event is drawn as a bar over its days rather than at its hours.
pub fn is_bar(e: &Instance) -> bool {
    e.all_day || e.first != e.last
}

/// The bars over the `days` days from `start`, longest first where they start together.
pub fn row(app: &App, start: NaiveDate, days: usize) -> Vec<Span> {
    let end = fmt::add_days(start, days as i64 - 1);
    let mut out: Vec<Span> = app
        .events
        .iter()
        .enumerate()
        .filter(|(_, e)| is_bar(e) && e.first <= end && e.last >= start)
        .map(|(event, e)| Span {
            event,
            from: (e.first - start).num_days().max(0) as usize,
            to: (e.last - start).num_days().min(days as i64 - 1) as usize,
            lane: 0,
            before: e.first < start,
            after: e.last > end,
        })
        .collect();
    out.sort_by(|a, b| a.from.cmp(&b.from).then(b.to.cmp(&a.to)).then_with(|| app.events[a.event].title.cmp(&app.events[b.event].title)));
    let at: Vec<(i32, i32)> = out.iter().map(|s| (s.from as i32, s.to as i32 + 1)).collect();
    for (s, (lane, _)) in out.iter_mut().zip(lanes(&at)) {
        s.lane = lane;
    }
    out
}
