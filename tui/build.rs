//! Links the calendar's core, built by Kotlin/Native as a static library (`:native`).
//!
//! The library is looked for in `WMCAL_CORE_LIB` (a folder holding `libwmcalcore.a`), or else
//! in `../native/build/bin/<kotlin target>/releaseStatic/`, the folder
//! `./gradlew :native:linkReleaseStatic<Target>` writes, with the target chosen from the Rust
//! target being built.
//!
//! A Kotlin/Native static library holds the Kotlin code and its runtime, but not the system
//! libraries those call, so they are named here:
//!
//! - The runtime is C++ and threaded: libc++ on macOS; libstdc++, pthread, dl and m on Linux.
//! - On macOS the runtime speaks to the Objective-C runtime and Foundation (its strings and
//!   autorelease pools), and Ktor's Darwin engine runs on NSURLSession (Foundation) and checks
//!   certificates with the Security framework. CoreFoundation and SystemConfiguration come with
//!   them; libiconv is what Foundation's text conversions sit on.
//! - On Linux, Ktor's engine is libcurl, which must be installed (libcurl4-openssl-dev or the
//!   like) to link.
//! - SQLite is compiled into the library by androidx.sqlite's bundled driver. If a build of
//!   `:sqlite` uses the system's SQLite instead, set `WMCAL_LINK_SQLITE=1`.
//!
//! `WMCAL_EXTRA_LIBS` (names, comma-separated, such as `z,rt`) adds any other library a
//! particular system turns out to need.

use std::env;
use std::path::PathBuf;

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-env-changed=WMCAL_CORE_LIB");
    println!("cargo:rerun-if-env-changed=WMCAL_LINK_SQLITE");
    println!("cargo:rerun-if-env-changed=WMCAL_EXTRA_LIBS");

    let os = env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    let arch = env::var("CARGO_CFG_TARGET_ARCH").unwrap_or_default();
    let kotlin_target = match (os.as_str(), arch.as_str()) {
        ("macos", "aarch64") => "macosArm64",
        ("macos", "x86_64") => "macosX64",
        ("linux", "x86_64") => "linuxX64",
        ("linux", "aarch64") => "linuxArm64",
        _ => panic!("wmcal builds for macOS and Linux on x86_64 and arm64; this target is {os}/{arch}"),
    };

    let dir = match env::var("WMCAL_CORE_LIB") {
        Ok(d) if !d.trim().is_empty() => PathBuf::from(d.trim()),
        _ => {
            let manifest = PathBuf::from(env::var("CARGO_MANIFEST_DIR").expect("CARGO_MANIFEST_DIR is set by cargo"));
            manifest.join("..").join("native").join("build").join("bin").join(kotlin_target).join("releaseStatic")
        }
    };
    let lib = dir.join("libwmcalcore.a");
    if !lib.exists() {
        let task = format!("{}{}", &kotlin_target[..1].to_uppercase(), &kotlin_target[1..]);
        panic!(
            "The calendar core is not built: {} is missing.\n\
             Build it first, from the repository's root:\n    ./gradlew :native:linkReleaseStatic{}\n\
             or point WMCAL_CORE_LIB at the folder that holds libwmcalcore.a.",
            lib.display(),
            task
        );
    }
    println!("cargo:rerun-if-changed={}", lib.display());
    println!("cargo:rustc-link-search=native={}", dir.display());
    println!("cargo:rustc-link-lib=static=wmcalcore");

    if os == "macos" {
        for framework in ["Foundation", "CoreFoundation", "Security", "SystemConfiguration"] {
            println!("cargo:rustc-link-lib=framework={framework}");
        }
        for lib in ["c++", "objc", "iconv"] {
            println!("cargo:rustc-link-lib=dylib={lib}");
        }
    } else {
        for lib in ["curl", "stdc++", "pthread", "dl", "m"] {
            println!("cargo:rustc-link-lib=dylib={lib}");
        }
    }

    if env::var("WMCAL_LINK_SQLITE").map(|v| v == "1").unwrap_or(false) {
        println!("cargo:rustc-link-lib=dylib=sqlite3");
    }
    if let Ok(extra) = env::var("WMCAL_EXTRA_LIBS") {
        for lib in extra.split(',').map(str::trim).filter(|l| !l.is_empty()) {
            println!("cargo:rustc-link-lib=dylib={lib}");
        }
    }
}
