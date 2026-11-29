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

use std::path::PathBuf;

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

    let dir = match data_dir {
        Some(d) if d.is_absolute() => d,
        Some(d) => std::env::current_dir().context("Cannot read the current folder")?.join(d),
        None => default_data_dir()?,
    };
    std::fs::create_dir_all(&dir).with_context(|| format!("Cannot make the data folder {}", dir.display()))?;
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
