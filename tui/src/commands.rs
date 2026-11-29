//! Everything the calendar can be told to do, once: the keys, the help and the command palette
//! all read this list.

use crossterm::event::KeyCode;
use fuzzy_matcher::skim::SkimMatcherV2;
use fuzzy_matcher::FuzzyMatcher;

use crate::app::View;
use crate::ui::icons::Icon;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Action {
    New,
    QuickAdd,
    Search,
    Today,
    Edit,
    Delete,
    Duplicate,
    Tick,
    Copy,
    Qr,
    Undo,
    View(View),
    Sidebar,
    Tasks,
    Calendars,
    Clock,
    Themes,
    Icons,
    Motion,
    Sync,
    Accounts,
    Reload,
    Palette,
    Help,
    Quit,
}

pub struct Command {
    pub action: Action,
    /// The key that does it, or none: then it is only in the palette.
    pub key: Option<char>,
    pub icon: Icon,
    pub group: &'static str,
    pub name: &'static str,
}

const fn c(action: Action, key: char, icon: Icon, group: &'static str, name: &'static str) -> Command {
    Command { action, key: Some(key), icon, group, name }
}

pub const COMMANDS: [Command; 29] = [
    c(Action::QuickAdd, 'a', Icon::Add, "Events", "Quick add: type a sentence"),
    c(Action::New, 'n', Icon::Calendar, "Events", "New event"),
    c(Action::Edit, 'e', Icon::Edit, "Events", "Edit the event"),
    c(Action::Delete, 'd', Icon::Delete, "Events", "Delete the event"),
    c(Action::Duplicate, 'y', Icon::Duplicate, "Events", "Duplicate the event"),
    c(Action::Tick, 'x', Icon::Done, "Events", "Tick a task off, or open it again"),
    c(Action::Copy, 'Y', Icon::Copy, "Events", "Copy the event as text"),
    c(Action::Qr, 'Q', Icon::Qr, "Events", "Show the event as a QR code"),
    c(Action::Undo, 'u', Icon::Undo, "Events", "Undo the last change"),
    c(Action::Search, '/', Icon::Search, "Events", "Search"),
    c(Action::View(View::Month), '1', Icon::Month, "Views", "Month"),
    c(Action::View(View::Week), '2', Icon::Week, "Views", "Week"),
    c(Action::View(View::Day), '3', Icon::Day, "Views", "Day"),
    c(Action::View(View::Agenda), '4', Icon::Agenda, "Views", "Agenda"),
    c(Action::View(View::Year), '5', Icon::Year, "Views", "Year"),
    c(Action::Today, 't', Icon::Today, "Views", "Go to today"),
    c(Action::Clock, 'z', Icon::Clock, "Views", "Big clock"),
    c(Action::Tasks, 'T', Icon::Task, "Views", "Tasks"),
    c(Action::Calendars, 'c', Icon::Shown, "Views", "Calendars: show and hide"),
    c(Action::Sidebar, 'b', Icon::Sidebar, "Look", "Sidebar on or off"),
    c(Action::Themes, 'p', Icon::Theme, "Look", "Theme"),
    c(Action::Icons, 'i', Icon::Month, "Look", "Nerd Font icons on or off"),
    Command { action: Action::Motion, key: None, icon: Icon::Motion, group: "Look", name: "Animations on or off" },
    c(Action::Sync, 's', Icon::Sync, "Calendar", "Sync every account now"),
    c(Action::Accounts, 'S', Icon::Accounts, "Calendar", "Accounts and their syncs"),
    c(Action::Reload, 'r', Icon::Reload, "Calendar", "Read the calendar again from disk"),
    c(Action::Palette, ':', Icon::Commands, "Calendar", "Every command (also Ctrl-P)"),
    c(Action::Help, '?', Icon::Keys, "Calendar", "Keys"),
    c(Action::Quit, 'q', Icon::Quit, "Calendar", "Quit"),
];

pub fn by_key(code: KeyCode) -> Option<Action> {
    let KeyCode::Char(k) = code else { return None };
    COMMANDS.iter().find(|c| c.key == Some(k)).map(|c| c.action)
}

/// The commands matching `query`, best first, as places in [`COMMANDS`], with the places in
/// each one's name that matched. All of them for an empty query.
pub fn find(query: &str) -> Vec<(usize, Vec<usize>)> {
    let list = COMMANDS.iter().enumerate().filter(|(_, c)| c.action != Action::Palette);
    let q = query.trim();
    if q.is_empty() {
        return list.map(|(i, _)| (i, Vec::new())).collect();
    }
    let matcher = SkimMatcherV2::default().ignore_case();
    let mut found: Vec<(i64, usize, Vec<usize>)> = list.filter_map(|(i, c)| matcher.fuzzy_indices(c.name, q).map(|(score, at)| (score, i, at))).collect();
    found.sort_by(|a, b| b.0.cmp(&a.0).then(a.1.cmp(&b.1)));
    found.into_iter().map(|(_, i, at)| (i, at)).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn no_key_does_two_things() {
        let mut keys: Vec<char> = COMMANDS.iter().filter_map(|c| c.key).collect();
        let n = keys.len();
        // The keys that move about are not commands, and must stay free.
        keys.extend("hjklHJKL".chars());
        keys.sort();
        keys.dedup();
        assert_eq!(keys.len(), n + 8);
    }

    #[test]
    fn commands_are_found_by_a_few_letters() {
        let first = |q: &str| find(q).first().map(|(i, _)| COMMANDS[*i].action);
        assert_eq!(first("theme"), Some(Action::Themes));
        assert_eq!(first("qr"), Some(Action::Qr));
        assert_eq!(first("AGENDA"), Some(Action::View(View::Agenda)));
        assert_eq!(first("zzzz"), None);
        assert_eq!(find("").len(), COMMANDS.len() - 1);
    }
}
