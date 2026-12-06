//! Reads a checked program on stdin and writes an object on stdout.
//!
//! A process rather than a library the JVM calls into. A program crosses once per build, so there
//! is nothing here for an in-process call to make faster, and a panic on this side ends this
//! process rather than the one that started it.
//!
//! `--library <directory>` writes, into the directory, the object, a C header, the declarations it
//! includes, a manifest and a shared library, and on stdout where it wrote each of them, one to a
//! line and in that order, so what a library is called on this host is said by the one that named
//! it. The library is the object; every object another Souther build wrote that `--with <object>`
//! names, once for each; and the runtime: the static archive the same `cargo build` put beside this executable, or the one
//! `--runtime <archive>` names.
//!
//! `--surface <directory>` writes the same, all but the shared library: what a host reads of one,
//! for a binding to be generated from where nothing is to load it. It links nothing, so it reads
//! no runtime.

use souther_native_driver::{Linking, NotLowered, ended, library_for, object_for};
use std::env;
use std::io::{Read, Write, stdin, stdout};
use std::path::PathBuf;
use std::process::ExitCode;

/// What the command line asked for.
enum Asked {
    /// The object, on stdout.
    Object,
    /// Everything a host needs, in a directory, or what it reads of a library where `linking`
    /// names no runtime.
    Library { into: PathBuf, linking: Linking },
}

fn asked() -> Result<Asked, String> {
    let mut into = None;
    let mut linked = true;
    let mut runtime = None;
    let mut builds = Vec::new();
    let mut arguments = env::args_os().skip(1);
    while let Some(argument) = arguments.next() {
        let Some(value) = arguments.next() else {
            return Err(format!("{argument:?} names a path, and none followed it"));
        };
        let value = PathBuf::from(value);
        match argument.to_str() {
            Some("--library") => {
                into = Some(value);
                linked = true;
            }
            Some("--surface") => {
                into = Some(value);
                linked = false;
            }
            Some("--runtime") => runtime = Some(value),
            Some("--with") => builds.push(value),
            _ => {
                return Err(format!(
                    "an argument this driver does not read: {argument:?}"
                ));
            }
        }
    }
    let Some(into) = into else {
        return if runtime.is_none() && builds.is_empty() {
            Ok(Asked::Object)
        } else {
            Err("--runtime and --with are read only with --library or --surface".to_string())
        };
    };
    let runtime = match (linked, runtime) {
        (false, None) => None,
        (false, Some(_)) => return Err("--runtime is read only with --library".to_string()),
        (true, Some(runtime)) => Some(runtime),
        (true, None) => Some(
            env::current_exe()
                .map_err(|it| format!("where this driver is: {it}"))?
                .with_file_name("libsouther_native_runtime.a"),
        ),
    };
    Ok(Asked::Library {
        into,
        linking: Linking { builds, runtime },
    })
}

/// Writes what was asked for on stdout, all of it: written and then flushed here, where a write
/// that fails is an error. Left to be flushed as the process ends, the last of it is written
/// after this has answered that it ended well, and a failure then is seen by nobody.
fn handed_back(answer: &[u8]) -> anyhow::Result<()> {
    use anyhow::Context;
    let mut out = stdout().lock();
    out.write_all(answer)
        .and_then(|()| out.flush())
        .context("could not write what was asked for on stdout")
}

/// Says `what` on stderr, where it can be said. Saying something is never what this was asked
/// for: a stderr that is closed, or a pipe nobody reads any more, leaves it unsaid and changes
/// nothing of what was written or of the number this ends with. `eprintln!` ends the process
/// where it cannot write, which would be a build that was placed ending as one that failed, and
/// a program not lowered ending with a number that does not say so.
fn say(what: &str) {
    let _ = writeln!(std::io::stderr(), "{what}");
}

fn main() -> ExitCode {
    let asked = match asked() {
        Ok(asked) => asked,
        Err(problem) => {
            say(&problem);
            return ExitCode::from(ended::BADLY);
        }
    };
    let mut document = String::new();
    if let Err(problem) = stdin().read_to_string(&mut document) {
        say(&format!(
            "could not read the program handed over on stdin: {problem}"
        ));
        return ExitCode::from(ended::BADLY);
    }

    let done = match asked {
        Asked::Object => object_for(&document).and_then(|object| handed_back(&object)),
        Asked::Library { into, linking } => {
            library_for(&document, &linking, &into).and_then(|written| {
                let mut said = String::new();
                for path in [
                    &written.object,
                    &written.header,
                    &written.declarations,
                    &written.manifest,
                ]
                .into_iter()
                .chain(&written.library)
                {
                    said.push_str(&format!("{}\n", path.display()));
                }
                // On stderr, which is where this says anything that is not what it was asked
                // for, and read by whoever started it whether or not it ended well.
                for note in &written.noted {
                    say(note);
                }
                handed_back(said.as_bytes())
            })
        }
    };
    match done {
        Ok(()) => ExitCode::from(ended::WITH_AN_OBJECT),
        Err(problem) => {
            // The whole of it: what was being done and everything that caused it to fail. The
            // first of them alone says what was being done and not why it could not be.
            say(&format!("{problem:#}"));
            // Which of the two it was, said as the number rather than left for the other side to
            // work out from the words.
            ExitCode::from(if problem.downcast_ref::<NotLowered>().is_some() {
                ended::NOT_LOWERED
            } else {
                ended::BADLY
            })
        }
    }
}
