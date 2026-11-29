//! Colours. Everything is drawn in truecolor, so colours can be blended and animated; on a
//! terminal with 256 colours the finished frame is brought down to them ([`Theme::finish`]).

use std::str::FromStr;

use ratatui::buffer::Buffer;
use ratatui::style::Color;
use ratatui_themes::ThemeName;

pub type Rgb = (u8, u8, u8);

/// `a` moved towards `b` by `t`, 0 to 1.
pub fn mix(a: Rgb, b: Rgb, t: f32) -> Rgb {
    let t = t.clamp(0.0, 1.0);
    let f = |x: u8, y: u8| (x as f32 + (y as f32 - x as f32) * t).round() as u8;
    (f(a.0, b.0), f(a.1, b.1), f(a.2, b.2))
}

pub fn color(c: Rgb) -> Color {
    Color::Rgb(c.0, c.1, c.2)
}

/// The colour as RGB, or `or` for one that is not (a cell nothing has been drawn on).
pub fn rgb_of(c: Color, or: Rgb) -> Rgb {
    match c {
        Color::Rgb(r, g, b) => (r, g, b),
        _ => or,
    }
}

/// How bright a colour looks, 0 to 255.
pub fn luma(c: Rgb) -> f32 {
    0.299 * c.0 as f32 + 0.587 * c.1 as f32 + 0.114 * c.2 as f32
}

/// How far apart two colours are in brightness, 1 to 21, as WCAG measures it.
pub fn contrast(a: Rgb, b: Rgb) -> f32 {
    let lin = |v: u8| {
        let s = v as f32 / 255.0;
        if s <= 0.03928 {
            s / 12.92
        } else {
            ((s + 0.055) / 1.055).powf(2.4)
        }
    };
    let l = |c: Rgb| 0.2126 * lin(c.0) + 0.7152 * lin(c.1) + 0.0722 * lin(c.2);
    let (x, y) = (l(a).max(l(b)), l(a).min(l(b)));
    (x + 0.05) / (y + 0.05)
}

/// Where a colour is around the wheel, in degrees; none for one that is all but grey.
fn hue(c: Rgb) -> Option<f32> {
    let (r, g, b) = (c.0 as f32, c.1 as f32, c.2 as f32);
    let (most, least) = (r.max(g).max(b), r.min(g).min(b));
    let d = most - least;
    if d < 40.0 {
        return None;
    }
    let h = if most == r {
        (g - b) / d
    } else if most == g {
        (b - r) / d + 2.0
    } else {
        (r - g) / d + 4.0
    };
    Some((h * 60.0).rem_euclid(360.0))
}

/// A calendar's ARGB colour.
pub fn argb(v: i64) -> Rgb {
    (((v >> 16) & 0xFF) as u8, ((v >> 8) & 0xFF) as u8, (v & 0xFF) as u8)
}

/// The app's own themes, beside those of ratatui-themes.
const OWN: [(&str, &str); 3] = [("auto", "Automatic"), ("midnight", "Midnight"), ("daylight", "Daylight")];

/// Every theme that can be picked: its key in the settings and its name.
pub fn all() -> Vec<(String, String)> {
    let own = OWN.iter().map(|(k, n)| (k.to_string(), n.to_string()));
    own.chain(ThemeName::all().iter().map(|t| (t.slug().to_string(), t.display_name().to_string()))).collect()
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Theme {
    pub bg: Rgb,
    /// The sidebar and the panes.
    pub side: Rgb,
    /// Popups, the selected row, keys.
    pub raised: Rgb,
    pub text: Rgb,
    pub muted: Rgb,
    pub faint: Rgb,
    pub accent: Rgb,
    pub red: Rgb,
    pub green: Rgb,
    pub orange: Rgb,
    /// What stands out most on the background: white on dark themes, black on light ones.
    pub strong: Rgb,
    pub light: bool,
    pub truecolor: bool,
}

pub fn truecolor() -> bool {
    match std::env::var("WMCAL_COLOR").unwrap_or_default().as_str() {
        "256" => false,
        "truecolor" | "24bit" => true,
        _ => matches!(std::env::var("COLORTERM").unwrap_or_default().as_str(), "truecolor" | "24bit"),
    }
}

impl Theme {
    /// The theme called `key`; "auto" and any other word go by whether the terminal is light.
    pub fn named(key: &str, light_terminal: bool, truecolor: bool) -> Theme {
        let theme = match key {
            "midnight" => Theme::midnight(truecolor),
            "daylight" => Theme::daylight(truecolor),
            _ => match ThemeName::from_str(key) {
                Ok(name) if key != "auto" => Theme::from_palette(name, truecolor),
                _ if light_terminal => Theme::daylight(truecolor),
                _ => Theme::midnight(truecolor),
            },
        };
        theme.legible()
    }

    /// Moves each colour text is written in away from the backgrounds until it can be read on
    /// all of them. Most are left as they are.
    fn legible(mut self) -> Theme {
        let (on, strong) = ([self.bg, self.side, self.raised], self.strong);
        let fix = |c: Rgb, least: f32| {
            let steps = (0..=20).map(|n| mix(c, strong, n as f32 / 20.0));
            steps.into_iter().find(|&x| on.iter().all(|&o| contrast(x, o) >= least)).unwrap_or(strong)
        };
        self.text = fix(self.text, 7.0);
        self.muted = fix(self.muted, 4.5);
        self.faint = fix(self.faint, 3.2);
        for c in [&mut self.accent, &mut self.red, &mut self.green, &mut self.orange] {
            *c = fix(*c, 3.6);
        }
        self
    }

    fn midnight(truecolor: bool) -> Theme {
        Theme {
            bg: (14, 17, 22),
            side: (19, 23, 31),
            raised: (30, 36, 48),
            text: (230, 233, 239),
            muted: (148, 157, 173),
            faint: (103, 112, 129),
            accent: (122, 162, 247),
            red: (247, 100, 120),
            green: (76, 195, 138),
            orange: (245, 162, 93),
            strong: (255, 255, 255),
            light: false,
            truecolor,
        }
    }

    fn daylight(truecolor: bool) -> Theme {
        Theme {
            bg: (252, 252, 254),
            side: (241, 243, 248),
            raised: (226, 230, 240),
            text: (30, 35, 48),
            muted: (86, 94, 112),
            faint: (120, 128, 146),
            accent: (42, 94, 214),
            red: (206, 36, 62),
            green: (20, 128, 76),
            orange: (184, 92, 10),
            strong: (0, 0, 0),
            light: true,
            truecolor,
        }
    }

    fn from_palette(name: ThemeName, truecolor: bool) -> Theme {
        let p = name.palette();
        let light = p.is_light();
        let bg = rgb_of(p.bg, if light { (255, 255, 255) } else { (0, 0, 0) });
        let strong = if light { (0, 0, 0) } else { (255, 255, 255) };
        // Some palettes' text is greyer than small text wants.
        let text = mix(rgb_of(p.fg, strong), strong, 0.15);
        let get = |c: Color| rgb_of(c, text);
        // Surfaces are lighter than a dark background. On one already half bright that would
        // cost the text its contrast, so there they are darker (and the other way about).
        let surface = |t: f32| {
            let c = mix(bg, text, t);
            if contrast(strong, c) >= 6.5 { c } else { mix(bg, if light { (255, 255, 255) } else { (0, 0, 0) }, t * 2.0) }
        };
        Theme {
            bg,
            side: surface(0.045),
            raised: surface(0.12),
            text,
            muted: mix(bg, text, 0.68),
            faint: mix(bg, text, 0.50),
            accent: get(p.accent),
            red: get(p.error),
            green: get(p.success),
            orange: get(p.warning),
            strong,
            light,
            truecolor,
        }
    }

    /// A calendar's colour, made light (or dark) enough to show on this theme's background.
    pub fn cal(&self, v: i64) -> Rgb {
        let mut c = argb(v);
        for _ in 0..12 {
            let l = luma(c);
            if (!self.light && l >= 118.0) || (self.light && l <= 150.0) {
                break;
            }
            c = mix(c, self.strong, 0.1);
        }
        c
    }

    /// `c` as a quiet background over `under`, never so strong that text on it is hard to read.
    pub fn tint(&self, under: Rgb, c: Rgb, amount: f32) -> Rgb {
        if !self.truecolor {
            return self.tint256(under, c, amount);
        }
        let ink = self.ink(c);
        let mut amount = amount;
        loop {
            let out = mix(under, c, amount);
            if amount <= 0.05 || contrast(out, ink) >= 4.5 {
                return out;
            }
            amount -= 0.03;
        }
    }

    /// A tint with 256 colours. They have few dark or pale ones, so the nearest to a tint is
    /// mostly a grey: this is the nearest in hue of those dark (or on a light theme, pale)
    /// enough to be a background. The faintest tints are grey, which is how what is over
    /// differs from what is to come.
    fn tint256(&self, under: Rgb, c: Rgb, amount: f32) -> Rgb {
        let ink = self.ink(c);
        let away = if self.light { (255, 255, 255) } else { (0, 0, 0) };
        let start = mix(under, self.text, if amount < 0.2 { 0.10 } else { 0.2 });
        let grey = (0..10).map(|n| mix(start, away, n as f32 / 10.0)).find(|&g| contrast(g, ink) >= 4.5).unwrap_or(away);
        let Some(hue) = hue(c).filter(|_| amount >= 0.2) else { return grey };
        let want = luma(mix(self.bg, c, 0.4));
        let steps = [0u8, 95, 135, 175, 215, 255];
        let mut best = (f32::MAX, grey);
        for n in 0..216usize {
            let x = (steps[n / 36], steps[n / 6 % 6], steps[n % 6]);
            let quiet = if self.light { x.0.min(x.1).min(x.2) >= 175 } else { x.0.max(x.1).max(x.2) <= 135 };
            let Some(h) = self::hue(x).filter(|_| quiet) else { continue };
            let apart = (h - hue).abs();
            let cost = apart.min(360.0 - apart) * 3.0 + (luma(x) - want).abs();
            if cost < best.0 && contrast(x, ink) >= 4.5 {
                best = (cost, x);
            }
        }
        best.1
    }

    /// The colours a bar over several days goes between, from its start to its end.
    pub fn bar(&self, c: Rgb) -> (Rgb, Rgb) {
        let start = self.tint(self.bg, c, 0.45);
        // The steps between two of 256 colours would be other colours altogether.
        (start, if self.truecolor { self.tint(self.bg, c, 0.26) } else { start })
    }

    /// `c` as text over its own tint, which with 256 colours is a stronger one.
    pub fn ink(&self, c: Rgb) -> Rgb {
        mix(c, self.strong, if self.truecolor { 0.74 } else { 0.9 })
    }

    /// Text over a full-strength colour: near black or white, whichever reads better.
    pub fn on(&self, c: Rgb) -> Rgb {
        let (dark, white) = ((10, 13, 18), (255, 255, 255));
        if contrast(dark, c) > contrast(white, c) {
            dark
        } else {
            white
        }
    }

    /// The thin lines between hours and weeks.
    pub fn line(&self, under: Rgb) -> Rgb {
        mix(under, self.text, if self.truecolor { 0.11 } else { 0.22 })
    }

    /// How full a day of the year view is, 0 (nothing) to 4: from the background to the accent
    /// and on past it, so the fullest days stand out in a pale theme too.
    pub fn heat(&self, level: u8) -> Rgb {
        let at = |t: f32| if t <= 1.0 { mix(self.bg, self.accent, t) } else { mix(self.accent, self.strong, t - 1.0) };
        let seen = |c: Rgb| if self.truecolor { None } else { Some(ansi256(c.0, c.1, c.2)) };
        let mut shade = mix(self.bg, self.text, 0.07);
        let mut t = 0.0f32;
        for start in [0.3, 0.62, 1.0, 1.4].into_iter().take(level.min(4) as usize) {
            t = t.max(start);
            // With 256 colours two shades can come out the same: then on to the next one.
            while seen(at(t)).is_some() && seen(at(t)) == seen(shade) && t < 2.0 {
                t += 0.05;
            }
            shade = at(t);
        }
        shade
    }

    /// Brings a finished frame down to 256 colours, where the terminal has no more.
    pub fn finish(&self, buf: &mut Buffer) {
        if self.truecolor {
            return;
        }
        for c in buf.content.iter_mut() {
            if let Color::Rgb(r, g, b) = c.fg {
                c.fg = Color::Indexed(ansi256(r, g, b));
            }
            if let Color::Rgb(r, g, b) = c.bg {
                c.bg = Color::Indexed(ansi256(r, g, b));
            }
        }
    }
}

/// The nearest colour of xterm's 256: the 6x6x6 cube or the grey ramp, whichever is closer.
pub fn ansi256(r: u8, g: u8, b: u8) -> u8 {
    let level = |v: u8| -> u8 {
        if v < 48 {
            0
        } else if v < 115 {
            1
        } else {
            (v - 35) / 40
        }
    };
    let steps = [0u8, 95, 135, 175, 215, 255];
    let (cr, cg, cb) = (level(r), level(g), level(b));
    let cube = 16 + 36 * cr + 6 * cg + cb;
    let dist = |x: u8, y: u8, z: u8| -> i32 {
        let (dx, dy, dz) = (x as i32 - r as i32, y as i32 - g as i32, z as i32 - b as i32);
        dx * dx + dy * dy + dz * dz
    };
    let cube_d = dist(steps[cr as usize], steps[cg as usize], steps[cb as usize]);
    let avg = (r as u32 + g as u32 + b as u32) / 3;
    let gi: u8 = if avg > 238 { 23 } else { (avg.saturating_sub(3) / 10).min(23) as u8 };
    let gv = 8 + 10 * gi;
    let grey_d = dist(gv, gv, gv);
    if grey_d < cube_d {
        232 + gi
    } else {
        cube
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_theme_can_be_read() {
        let cals = [0xFF1E5BC6u32, 0xFF2E9E5B, 0xFFE8711A, 0xFFD0312D, 0xFFFFEB3B, 0xFF000000, 0xFFFFFFFF, 0xFF7B1FA2];
        for (key, _) in all() {
            for true_color in [true, false] {
                let t = Theme::named(&key, false, true_color);
                for under in [t.bg, t.side, t.raised] {
                    for (name, c, least) in [("text", t.text, 4.5), ("muted", t.muted, 4.5), ("faint", t.faint, 3.0), ("accent", t.accent, 3.5), ("red", t.red, 3.5), ("green", t.green, 3.5)] {
                        assert!(contrast(c, under) >= least, "{key}: {name} {}", contrast(c, under));
                    }
                }
                assert!(contrast(t.on(t.accent), t.accent) >= 4.0, "{key}: on accent");
                let shades: Vec<Rgb> = (0..5).map(|l| t.heat(l)).collect();
                for (l, shade) in shades.iter().enumerate() {
                    assert!(contrast(t.on(*shade), *shade) >= 4.0, "{key}: day of shade {l}");
                    let (r, g, b) = *shade;
                    assert!(l == 0 || true_color || ansi256(r, g, b) != ansi256(shades[l - 1].0, shades[l - 1].1, shades[l - 1].2), "{key}: shades {l} and the one before look the same");
                }
                for v in cals {
                    let c = t.cal(v as i64);
                    for amount in [0.28, 0.45] {
                        let card = t.tint(t.bg, c, amount);
                        assert!(contrast(t.ink(c), card) >= 3.6, "{key} {v:x}: card text {}", contrast(t.ink(c), card));
                    }
                    assert!(contrast(t.on(c), c) >= 4.0, "{key} {v:x}: chosen text");
                }
            }
        }
    }

    #[test]
    fn auto_goes_by_the_terminal_and_unknown_names_are_auto() {
        assert!(Theme::named("auto", true, true).light);
        assert!(!Theme::named("auto", false, true).light);
        assert!(Theme::named("no such theme", true, true).light);
        assert!(!Theme::named("dracula", true, true).light);
        let keys = all();
        let mut seen: Vec<&String> = keys.iter().map(|(k, _)| k).collect();
        seen.sort();
        seen.dedup();
        assert_eq!(seen.len(), keys.len());
    }

    #[test]
    fn tints_keep_their_hue_in_256_colours() {
        for light in [false, true] {
            let t = Theme::named("auto", light, false);
            let mut seen: Vec<Rgb> = Vec::new();
            for (name, v) in [("blue", 0xFF1E5BC6u32), ("green", 0xFF2E9E5B), ("orange", 0xFFE8711A), ("red", 0xFFD0312D), ("purple", 0xFF7B1FA2)] {
                let c = t.cal(v as i64);
                let tint = t.tint(t.bg, c, 0.28);
                let (a, b) = (hue(c).unwrap(), hue(tint).unwrap_or_else(|| panic!("{name} came out grey: {tint:?}")));
                let apart = (a - b).abs();
                assert!(apart.min(360.0 - apart) < 26.0, "{name}: {c:?} became {tint:?}");
                assert!(!seen.contains(&tint), "{name} looks like another colour: {tint:?}");
                seen.push(tint);
                // Already one of the 256, so the finished frame has just this colour.
                let i = ansi256(tint.0, tint.1, tint.2) as usize - 16;
                let steps = [0u8, 95, 135, 175, 215, 255];
                assert_eq!((steps[i / 36], steps[i / 6 % 6], steps[i % 6]), tint, "{name}");
            }
        }
    }

    #[test]
    fn nearest_of_256() {
        assert_eq!(ansi256(255, 0, 0), 196);
        assert_eq!(ansi256(0, 0, 0), 16);
        assert_eq!(ansi256(255, 255, 255), 231);
        assert_eq!(ansi256(128, 128, 128), 244);
    }
}
