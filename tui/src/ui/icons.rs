//! Icons. With a Nerd Font they are its glyphs, and pills get round ends; without one, plain
//! Unicode marks where there is a good one and nothing where there is not.
//!
//! A program cannot ask a terminal which font it has. Some terminals carry the Nerd Font
//! symbols themselves, and there they are on from the start; anywhere else `i` turns them on.

use nerd_font_symbols::{md, ple};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Icon {
    Logo,
    Month,
    Week,
    Day,
    Agenda,
    Year,
    Calendar,
    Where,
    Bell,
    Repeat,
    People,
    Notes,
    Link,
    Zone,
    Clock,
    Next,
    Busy,
    Task,
    Done,
    Sync,
    Search,
    Add,
    Bad,
    Good,
    Lock,
    Shown,
    Hidden,
    Edit,
    Delete,
    Copy,
    Duplicate,
    Qr,
    Theme,
    Keys,
    Accounts,
    Sidebar,
    Motion,
    Undo,
    Reload,
    Quit,
    Commands,
    Today,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Icons {
    pub nerd: bool,
}

impl Icons {
    /// `WMCAL_ICONS` (nerd or plain) decides; then what the person chose; then the terminal.
    pub fn detect(saved: Option<&str>) -> Icons {
        let env = std::env::var("WMCAL_ICONS").unwrap_or_default();
        Icons { nerd: Icons::choose(&env, saved, &std::env::var("TERM_PROGRAM").unwrap_or_default(), &std::env::var("TERM").unwrap_or_default()) }
    }

    fn choose(env: &str, saved: Option<&str>, program: &str, term: &str) -> bool {
        for word in [Some(env), saved] {
            match word {
                Some("nerd") => return true,
                Some("plain") => return false,
                _ => {}
            }
        }
        // These come with the symbols built in.
        matches!(program.to_lowercase().as_str(), "ghostty" | "wezterm") || matches!(term, "xterm-ghostty" | "xterm-kitty")
    }

    pub fn key(&self) -> &'static str {
        if self.nerd {
            "nerd"
        } else {
            "plain"
        }
    }

    pub fn get(&self, i: Icon) -> &'static str {
        let (nerd, plain) = match i {
            Icon::Logo => (md::MD_CALENDAR_CLOCK, "◆"),
            Icon::Month => (md::MD_CALENDAR_MONTH, ""),
            Icon::Week => (md::MD_CALENDAR_WEEK, ""),
            Icon::Day => (md::MD_CALENDAR_TODAY, ""),
            Icon::Agenda => (md::MD_VIEW_AGENDA, ""),
            Icon::Year => (md::MD_CALENDAR_MULTIPLE, ""),
            Icon::Calendar => (md::MD_CALENDAR_BLANK, ""),
            Icon::Where => (md::MD_MAP_MARKER, ""),
            Icon::Bell => (md::MD_BELL_OUTLINE, ""),
            Icon::Repeat => (md::MD_REPEAT, "↻"),
            Icon::People => (md::MD_ACCOUNT_GROUP, ""),
            Icon::Notes => (md::MD_NOTE_TEXT, ""),
            Icon::Link => (md::MD_LINK_VARIANT, ""),
            Icon::Zone => (md::MD_EARTH, ""),
            Icon::Clock => (md::MD_CLOCK_OUTLINE, ""),
            Icon::Next => (md::MD_TIMER_SAND, ""),
            Icon::Busy => (md::MD_CHART_BAR, ""),
            Icon::Task => (md::MD_CHECKBOX_BLANK_CIRCLE_OUTLINE, "○"),
            Icon::Done => (md::MD_CHECK_CIRCLE, "✓"),
            Icon::Sync => (md::MD_SYNC, ""),
            Icon::Search => (md::MD_MAGNIFY, "/"),
            Icon::Add => (md::MD_CALENDAR_PLUS, "+"),
            Icon::Bad => (md::MD_ALERT_CIRCLE, "!"),
            Icon::Good => (md::MD_CHECK, "✓"),
            Icon::Lock => (md::MD_LOCK, ""),
            Icon::Shown => (md::MD_EYE, "●"),
            Icon::Hidden => (md::MD_EYE_OFF, "○"),
            Icon::Edit => (md::MD_PENCIL, ""),
            Icon::Delete => (md::MD_DELETE_OUTLINE, ""),
            Icon::Copy | Icon::Duplicate => (md::MD_CONTENT_COPY, ""),
            Icon::Qr => (md::MD_QRCODE, ""),
            Icon::Theme => (md::MD_PALETTE, ""),
            Icon::Keys => (md::MD_KEYBOARD, ""),
            Icon::Accounts => (md::MD_SERVER_NETWORK, ""),
            Icon::Sidebar => (md::MD_DOCK_LEFT, ""),
            Icon::Motion => (md::MD_ANIMATION_PLAY, ""),
            Icon::Undo => (md::MD_UNDO, ""),
            Icon::Reload => (md::MD_REFRESH, ""),
            Icon::Quit => (md::MD_POWER, ""),
            Icon::Commands => (md::MD_CHEVRON_RIGHT, "›"),
            Icon::Today => (md::MD_CALENDAR_STAR, ""),
        };
        if self.nerd {
            nerd
        } else {
            plain
        }
    }

    /// "icon text", or the text alone where there is no icon. The space matters: in many Nerd
    /// Fonts a glyph is drawn wider than its one cell.
    pub fn label(&self, i: Icon, text: &str) -> String {
        match self.get(i) {
            "" => text.to_string(),
            g => format!("{g} {text}"),
        }
    }

    /// The round ends of a pill.
    pub fn caps(&self) -> Option<(&'static str, &'static str)> {
        self.nerd.then_some((ple::PLE_LEFT_HALF_CIRCLE_THICK, ple::PLE_RIGHT_HALF_CIRCLE_THICK))
    }

    /// What goes before an event's title: its own emoji, as on the phone, or with a Nerd Font a
    /// glyph its title suggests.
    pub fn event<'a>(&self, own: Option<&'a str>, title: &str) -> Option<&'a str> {
        if let Some(e) = own.filter(|e| !e.is_empty() && super::width(e) <= 2 && !e.is_ascii()) {
            return Some(e);
        }
        if !self.nerd {
            return None;
        }
        guess(title)
    }
}

/// A glyph for a title, by its words. A word matches from its start, so "run" is in "running"
/// but not in "brunch".
fn guess(title: &str) -> Option<&'static str> {
    const WORDS: [(&str, &[&str]); 21] = [
        (md::MD_CAKE_VARIANT, &["birthday", "anniversary"]),
        (md::MD_DUMBBELL, &["gym", "workout", "yoga", "pilates", "fitness"]),
        (md::MD_RUN, &["run ", "running", "marathon", "jog"]),
        (md::MD_AIRPLANE, &["flight", "airport", "fly "]),
        (md::MD_PALM_TREE, &["holiday", "vacation", "trip", "travel"]),
        (md::MD_TOOTH, &["dentist", "dental", "orthodont"]),
        (md::MD_STETHOSCOPE, &["doctor", "hospital", "clinic", "checkup", "check-up", "therapy"]),
        (md::MD_CONTENT_CUT, &["haircut", "barber", "salon"]),
        (md::MD_COFFEE, &["coffee", "tea with", "café", "cafe"]),
        (md::MD_SILVERWARE_FORK_KNIFE, &["lunch", "dinner", "breakfast", "brunch", "restaurant", "supper"]),
        (md::MD_MOVIE, &["movie", "cinema", "film"]),
        (md::MD_MUSIC, &["concert", "music", "gig ", "band practice"]),
        (md::MD_BOOK_OPEN_VARIANT, &["book", "reading", "library"]),
        (md::MD_SCHOOL, &["class", "lecture", "exam", "school", "lesson", "course"]),
        (md::MD_CART, &["shopping", "groceries", "market"]),
        (md::MD_SOCCER, &["football", "soccer", "match"]),
        (md::MD_TRAIN, &["train "]),
        (md::MD_PAW, &["vet ", "dog ", "cat "]),
        (md::MD_PARTY_POPPER, &["party", "wedding", "celebrat"]),
        (md::MD_PHONE, &["call", "phone"]),
        (md::MD_ACCOUNT_GROUP, &["standup", "stand-up", "meeting", "sync ", "1:1", "review", "retro", "planning", "interview"]),
    ];
    let t = format!(" {} ", title.to_lowercase());
    WORDS.iter().find(|(_, words)| words.iter().any(|w| t.contains(&format!(" {w}")))).map(|(g, _)| *g)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn what_is_asked_for_comes_before_what_is_guessed() {
        assert!(Icons::choose("nerd", Some("plain"), "Apple_Terminal", "xterm-256color"));
        assert!(!Icons::choose("plain", Some("nerd"), "ghostty", "xterm-ghostty"));
        assert!(Icons::choose("", Some("nerd"), "Apple_Terminal", "xterm-256color"));
        assert!(!Icons::choose("", Some("plain"), "WezTerm", ""));
        assert!(Icons::choose("", None, "WezTerm", ""));
        assert!(Icons::choose("", None, "", "xterm-kitty"));
        assert!(!Icons::choose("", None, "Apple_Terminal", "xterm-256color"));
    }

    #[test]
    fn titles_suggest_glyphs_by_whole_words() {
        assert_eq!(guess("Gym"), Some(md::MD_DUMBBELL));
        assert_eq!(guess("Mum's birthday"), Some(md::MD_CAKE_VARIANT));
        assert_eq!(guess("Sunday brunch"), Some(md::MD_SILVERWARE_FORK_KNIFE));
        assert_eq!(guess("Morning run"), Some(md::MD_RUN));
        assert_eq!(guess("Recall notes"), None);
        assert_eq!(guess("Constrain the model"), None);
        assert_eq!(guess(""), None);
    }

    #[test]
    fn an_events_own_emoji_wins_and_a_sticker_id_is_not_shown() {
        let (nerd, plain) = (Icons { nerd: true }, Icons { nerd: false });
        assert_eq!(plain.event(Some("🎂"), "x"), Some("🎂"));
        assert_eq!(nerd.event(Some("🎂"), "Gym"), Some("🎂"));
        assert_eq!(plain.event(Some("sticker_12"), "Gym"), None);
        assert_eq!(nerd.event(Some("sticker_12"), "Gym"), Some(md::MD_DUMBBELL));
        assert_eq!(plain.event(None, "Gym"), None);
    }
}
