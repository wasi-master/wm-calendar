//! The commands for scripts: each does one thing through the core and prints what it did.

use std::collections::HashMap;
use std::path::PathBuf;

use anyhow::{anyhow, Context, Result};
use chrono::NaiveDate;
use serde_json::{json, Value};

use crate::ffi::Core;
use crate::fmt;
use crate::model::{self, Calendar, Instance, ItemDetail, Status, SyncRun, Task};

pub fn run(core: &Core, status: &Status, args: &[String]) -> Result<i32> {
    let cmd = args[0].as_str();
    let rest = &args[1..];
    match cmd {
        "agenda" => agenda(core, status, rest),
        "add" => add(core, status, rest),
        "sync" => sync(core),
        "import" => import(core, rest),
        "export" => export(core, rest),
        "calendars" => calendars(core, rest),
        "tasks" => tasks(core, status, rest),
        _ => Err(anyhow!("No command “{cmd}”. wmcal --help lists them.")),
    }
}

/// The value after `--name`, if given.
fn opt(rest: &[String], name: &str) -> Result<Option<String>> {
    match rest.iter().position(|a| a == name) {
        Some(i) => rest.get(i + 1).cloned().map(Some).ok_or_else(|| anyhow!("{name} needs a value")),
        None => Ok(rest.iter().find_map(|a| a.strip_prefix(&format!("{name}=")).map(str::to_string))),
    }
}

fn flag(rest: &[String], name: &str) -> bool {
    rest.iter().any(|a| a == name)
}

/// The words that are not options or their values.
fn words(rest: &[String], with_values: &[&str]) -> Vec<String> {
    let mut out = Vec::new();
    let mut skip = false;
    for a in rest {
        if skip {
            skip = false;
            continue;
        }
        if with_values.contains(&a.as_str()) {
            skip = true;
            continue;
        }
        if a.starts_with("--") {
            continue;
        }
        out.push(a.clone());
    }
    out
}

fn absolute(p: &str) -> Result<String> {
    let path = PathBuf::from(p);
    let full = if path.is_absolute() { path } else { std::env::current_dir().context("Cannot read the current folder")?.join(path) };
    full.to_str().map(str::to_string).ok_or_else(|| anyhow!("The path is not UTF-8"))
}

fn calendar_list(core: &Core) -> Result<Vec<Calendar>> {
    model::from_value(core.call("calendars", &Value::Null)?, "calendars")
}

fn today(status: &Status) -> NaiveDate {
    model::parse_day(&status.today).unwrap_or_else(|| chrono::Local::now().date_naive())
}

fn agenda(core: &Core, status: &Status, rest: &[String]) -> Result<i32> {
    let days: i64 = match opt(rest, "--days")? {
        Some(n) => n.parse().map_err(|_| anyhow!("--days takes a number"))?,
        None => 7,
    };
    let days = days.clamp(1, 366);
    let from = today(status);
    let to = fmt::add_days(from, days - 1);
    let v = core.call("instances", &json!({ "from": model::day_text(from), "to": model::day_text(to) }))?;
    if flag(rest, "--json") {
        println!("{}", serde_json::to_string_pretty(&v)?);
        return Ok(0);
    }
    let list: Vec<Instance> = model::instances(v)?;
    let names: HashMap<i64, String> = calendar_list(core)?.into_iter().map(|c| (c.id, c.title)).collect();
    let mut any = false;
    let mut d = from;
    while d <= to {
        let on: Vec<&Instance> = list.iter().filter(|i| i.touches(d)).collect();
        if !on.is_empty() {
            if any {
                println!();
            }
            any = true;
            println!("{}", fmt::day_long(d));
            for i in on {
                let mut line = format!("  {:<13} ", fmt::span_on(i, d, status.use24h));
                if i.task {
                    line.push_str(if i.done { "[x] " } else { "[ ] " });
                }
                line.push_str(if i.title.is_empty() { "(no title)" } else { i.title.as_str() });
                if !i.location.is_empty() {
                    line.push_str(&format!(" · {}", i.location));
                }
                if let Some(n) = names.get(&i.calendar) {
                    line.push_str(&format!("  ({n})"));
                }
                println!("{line}");
            }
        }
        d = fmt::add_days(d, 1);
    }
    if !any {
        println!("Nothing in the next {days} day{}.", if days == 1 { "" } else { "s" });
    }
    Ok(0)
}

/// "Thu 3 Dec 2026, 10:00–11:00" for an item as the core describes it.
fn when(d: &ItemDetail, h24: bool) -> String {
    let (s, e) = (model::parse_wall(&d.start), model::parse_wall(&d.end));
    match (s, e) {
        (Some(s), Some(e)) if d.all_day => {
            let last = fmt::add_days(e.date(), -1).max(s.date());
            if last == s.date() {
                format!("{}, all day", fmt::day_long(s.date()))
            } else {
                format!("{} to {}, all day", fmt::day_long(s.date()), fmt::day_long(last))
            }
        }
        (Some(s), Some(e)) if s.date() == e.date() => format!("{}, {}–{}", fmt::day_long(s.date()), fmt::hm(s, h24), fmt::hm(e, h24)),
        (Some(s), Some(e)) => format!("{} {} to {} {}", fmt::day_long(s.date()), fmt::hm(s, h24), fmt::day_long(e.date()), fmt::hm(e, h24)),
        _ => d.start.clone(),
    }
}

fn add(core: &Core, status: &Status, rest: &[String]) -> Result<i32> {
    let text = words(rest, &["--calendar"]).join(" ");
    if text.trim().is_empty() {
        return Err(anyhow!("Say what to add: wmcal add \"lunch with Sam tomorrow at 1\""));
    }
    let mut draft = json!({ "text": text });
    if let Some(c) = opt(rest, "--calendar")? {
        draft["calendar"] = json!(c);
    }
    let saved = core.call("save", &draft)?;
    let id = saved.get("id").and_then(Value::as_i64).ok_or_else(|| anyhow!("The core saved nothing"))?;
    let item: ItemDetail = model::from_value(core.call("item", &json!({ "id": id }))?, "event")?;
    let title = if item.title.is_empty() { "(no title)" } else { item.title.as_str() };
    let mut line = format!("Saved “{title}”, {}", when(&item, status.use24h));
    if let Some(c) = &item.calendar_title {
        line.push_str(&format!(", in {c}"));
    }
    if let Some(r) = &item.rrule {
        line.push_str(&format!(", {}", fmt::rrule_words(r)));
    }
    if !item.location.is_empty() {
        line.push_str(&format!(", at {}", item.location));
    }
    println!("{line}.");
    Ok(0)
}

fn sync(core: &Core) -> Result<i32> {
    let accounts: Vec<model::Account> = model::from_value(core.call("accounts", &Value::Null)?, "accounts")?;
    let labels: HashMap<i64, String> = accounts.iter().map(|a| (a.id, a.label.clone())).collect();
    let v = core.call("sync", &json!({}))?;
    let runs: Vec<SyncRun> = model::from_value(v.get("runs").cloned().unwrap_or(Value::Null), "sync runs")?;
    if runs.is_empty() {
        println!("No accounts to sync.");
        return Ok(0);
    }
    let mut failed = false;
    for r in &runs {
        let name = labels.get(&r.account).cloned().unwrap_or_else(|| format!("Account {}", r.account));
        if r.ok {
            if r.added + r.updated + r.removed == 0 {
                println!("{name}: up to date");
            } else {
                println!("{name}: {} added, {} changed, {} removed", r.added, r.updated, r.removed);
            }
        } else {
            failed = true;
            println!("{name}: failed: {}", r.message.clone().unwrap_or_default());
        }
    }
    Ok(if failed { 1 } else { 0 })
}

fn import(core: &Core, rest: &[String]) -> Result<i32> {
    let files = words(rest, &["--calendar", "--mode"]);
    let file = files.first().ok_or_else(|| anyhow!("Name the file: wmcal import FILE.ics"))?;
    let mut args = json!({ "path": absolute(file)? });
    if let Some(c) = opt(rest, "--calendar")? {
        args["calendar"] = json!(c);
    }
    if let Some(m) = opt(rest, "--mode")? {
        args["mode"] = json!(m);
    }
    let r = core.call("import_ics", &args)?;
    let n = |k: &str| r.get(k).and_then(Value::as_i64).unwrap_or(0);
    println!(
        "Imported {}: {} added, {} updated, {} already there, {} in another calendar{}.",
        file,
        n("added"),
        n("updated"),
        n("same"),
        n("elsewhere"),
        if n("skipped") > 0 { format!(", {} skipped", n("skipped")) } else { String::new() }
    );
    Ok(0)
}

fn export(core: &Core, rest: &[String]) -> Result<i32> {
    let files = words(rest, &["--calendar"]);
    let file = files.first().ok_or_else(|| anyhow!("Name the file: wmcal export FILE.ics"))?;
    let mut args = json!({ "path": absolute(file)? });
    if let Some(name) = opt(rest, "--calendar")? {
        let cal = calendar_list(core)?
            .into_iter()
            .find(|c| c.title.eq_ignore_ascii_case(&name) || c.id.to_string() == name)
            .ok_or_else(|| anyhow!("No calendar called “{name}”"))?;
        args["calendars"] = json!([cal.id]);
    }
    let r = core.call("export_ics", &args)?;
    let events = r.get("events").and_then(Value::as_i64).unwrap_or(0);
    let cals = r.get("calendars").and_then(Value::as_i64).unwrap_or(0);
    println!("Wrote {events} events from {cals} calendar{} to {file}.", if cals == 1 { "" } else { "s" });
    Ok(0)
}

fn calendars(core: &Core, rest: &[String]) -> Result<i32> {
    let v = core.call("calendars", &Value::Null)?;
    if flag(rest, "--json") {
        println!("{}", serde_json::to_string_pretty(&v)?);
        return Ok(0);
    }
    let list: Vec<Calendar> = model::from_value(v, "calendars")?;
    for c in list {
        let holds = match (c.events, c.tasks) {
            (true, true) => "events, tasks",
            (false, true) => "tasks",
            _ => "events",
        };
        println!(
            "{:>4}  {}  {}{}  ({holds}{}{})",
            c.id,
            if c.visible { "shown " } else { "hidden" },
            c.title,
            if c.default { " *" } else { "" },
            if c.writable { "" } else { ", read only" },
            if c.source.is_empty() { String::new() } else { format!(", {}", c.source.to_lowercase()) }
        );
    }
    Ok(0)
}

fn tasks(core: &Core, status: &Status, rest: &[String]) -> Result<i32> {
    let v = core.call("tasks", &json!({ "done": flag(rest, "--done") }))?;
    if flag(rest, "--json") {
        println!("{}", serde_json::to_string_pretty(&v)?);
        return Ok(0);
    }
    let list: Vec<Task> = model::from_value(v, "tasks")?;
    if list.is_empty() {
        println!("No tasks.");
        return Ok(0);
    }
    for t in list {
        let due = match t.due.as_deref().and_then(model::parse_wall) {
            Some(d) if t.all_day => format!("  due {}", fmt::day_short(d.date())),
            Some(d) => format!("  due {} {}", fmt::day_short(d.date()), fmt::hm(d, status.use24h)),
            None => String::new(),
        };
        println!("{} {}{}", if t.done { "[x]" } else { "[ ]" }, t.title, due);
    }
    Ok(0)
}
