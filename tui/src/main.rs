//! wmcal: WM Calendar in the terminal.
//!
//! With no command it opens the calendar full screen; with one (`agenda`, `add`, `sync`,
//! `import`, `export`, `calendars`, `tasks`) it does that and prints the result, for scripts.
//! The calendar is the desktop app's own file, in the data folder MULTIPLATFORM.md names, so
//! the two apps show one calendar.

mod app;
mod cli;
mod commands;
mod ffi;
mod fmt;
mod model;
mod share;
mod ui;

use std::fs::{DirBuilder, Permissions};
use std::io;
use std::os::unix::fs::{DirBuilderExt, PermissionsExt};
use std::path::{Path, PathBuf};

use anyhow::{anyhow, Context, Result};

const USAGE: &str = "\
wmcal: WM Calendar in the terminal

Usage:
  wmcal [--data-dir DIR]                     open the calendar
  wmcal agenda [--days N] [--json]           what is coming up (7 days)
  wmcal add \"<sentence>\"                     add an event as quick add reads it
  wmcal sync                                 sync every account now
  wmcal import FILE.ics [--calendar NAME] [--mode skip|replace|both]
  wmcal export FILE.ics [--calendar NAME]
  wmcal calendars [--json]
  wmcal tasks [--done] [--json]

Options:
  --data-dir DIR   the calendar's folder (by default the desktop app's)
  -h, --help       this help
  -V, --version    the version

Press ? in the calendar for its keys.";

/// The desktop app's data folder (MULTIPLATFORM.md): Application Support on macOS,
/// $XDG_DATA_HOME on Linux, %APPDATA% on Windows.
fn default_data_dir() -> Result<PathBuf> {
    let base = dirs::data_dir().ok_or_else(|| anyhow!("This system has no data folder for the user; give one with --data-dir"))?;
    Ok(if cfg!(target_os = "linux") { base.join("wm-calendar") } else { base.join("WM Calendar") })
}

/// Makes a folder, and any above it that are missing, for its owner alone. One already there
/// is left as it is.
fn make_private_dir(dir: &Path) -> io::Result<()> {
    DirBuilder::new().recursive(true).mode(0o700).create(dir)
}

/// Takes a folder away from everyone but its owner, as the desktop app does.
fn keep_private(dir: &Path) -> io::Result<()> {
    if std::fs::metadata(dir)?.permissions().mode() & 0o077 != 0 {
        std::fs::set_permissions(dir, Permissions::from_mode(0o700))?;
    }
    Ok(())
}

fn main() {
    let code = match run() {
        Ok(code) => code,
        Err(e) => {
            eprintln!("wmcal: {e:#}");
            1
        }
    };
    std::process::exit(code);
}

fn run() -> Result<i32> {
    let mut args: Vec<String> = std::env::args().skip(1).collect();
    let mut data_dir: Option<PathBuf> = None;
    let mut i = 0;
    while i < args.len() {
        if args[i] == "--data-dir" {
            let v = args.get(i + 1).cloned().ok_or_else(|| anyhow!("--data-dir needs a folder"))?;
            data_dir = Some(PathBuf::from(v));
            args.drain(i..i + 2);
        } else if let Some(v) = args[i].strip_prefix("--data-dir=") {
            data_dir = Some(PathBuf::from(v));
            args.remove(i);
        } else {
            i += 1;
        }
    }
    match args.first().map(String::as_str) {
        Some("-h") | Some("--help") | Some("help") => {
            println!("{USAGE}");
            return Ok(0);
        }
        Some("-V") | Some("--version") => {
            println!("wmcal {}", env!("CARGO_PKG_VERSION"));
            return Ok(0);
        }
        _ => {}
    }

    let ours = data_dir.is_none();
    let dir = match data_dir {
        Some(d) if d.is_absolute() => d,
        Some(d) => std::env::current_dir().context("Cannot read the current folder")?.join(d),
        None => default_data_dir()?,
    };
    make_private_dir(&dir).with_context(|| format!("Cannot make the data folder {}", dir.display()))?;
    if ours {
        // Only the calendar's own folder: one given with --data-dir may hold other things.
        if let Err(e) = keep_private(&dir) {
            eprintln!("wmcal: cannot make {} private: {e}", dir.display());
        }
    }
    let dir_text = dir.to_str().ok_or_else(|| anyhow!("The data folder's name is not UTF-8: {}", dir.display()))?;

    let (core, status) = ffi::Core::open(dir_text).context("Cannot open the calendar")?;
    let status: model::Status = model::from_value(status, "status")?;
    if args.is_empty() {
        app::run(core, status)?;
        Ok(0)
    } else {
        cli::run(&core, &status, &args)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn new_folders_are_private_and_others_are_left_alone() {
        let mode = |p: &Path| std::fs::metadata(p).unwrap().permissions().mode() & 0o777;
        let top = std::env::temp_dir().join(format!("wmcal-dirs-{}", std::process::id()));
        let open = top.join("open");
        std::fs::create_dir_all(&open).unwrap();
        std::fs::set_permissions(&open, Permissions::from_mode(0o755)).unwrap();

        let new = open.join("a").join("b");
        make_private_dir(&new).unwrap();
        assert_eq!((mode(&new), mode(&open.join("a"))), (0o700, 0o700));
        make_private_dir(&open).unwrap();
        assert_eq!(mode(&open), 0o755);

        keep_private(&open).unwrap();
        assert_eq!(mode(&open), 0o700);
        std::fs::remove_dir_all(&top).unwrap();
    }
}
