//! What the driver says when something fails is said whole.
//!
//! The driver is a process nobody watches: what it says on stderr is all that whoever started it
//! has of why it wrote nothing. Two things each lost most of that, and each is held here by
//! reading the sources, since neither shows in what a run that goes well writes.
//!
//! A call into the file system that fails says the system's reason and nothing of the call, so
//! one handed on with a bare `?` tells its reader "No such file or directory" of a path it does
//! not name. Every such call says what it was doing to what (`src/files.rs`), or says the same
//! where it stands.
//!
//! And an error that says what was being done carries what the system said as its cause, which
//! is printed only where the whole chain is asked for.

use std::fs;
use std::path::{Path, PathBuf};

/// Every Rust file of the driver's own sources.
fn sources(directory: &Path, into: &mut Vec<PathBuf>) {
    for entry in fs::read_dir(directory).unwrap() {
        let path = entry.unwrap().path();
        if path.is_dir() {
            sources(&path, into);
        } else if path.extension().is_some_and(|it| it == "rs") {
            into.push(path);
        }
    }
}

/// What of `text` is the driver's and not a test of it: everything above the module of tests a
/// file ends with.
fn of_the_driver(text: &str) -> &str {
    text.find("#[cfg(test)]")
        .or_else(|| text.find("#[cfg(all(test"))
        .map_or(text, |tests| &text[..tests])
}

#[test]
fn no_call_into_the_file_system_fails_without_saying_what_it_was_asked() {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("src");
    let mut files = Vec::new();
    sources(&root, &mut files);
    assert!(
        files.len() > 10,
        "the driver's sources are read from {root:?}"
    );

    let mut bare = Vec::new();
    for file in &files {
        let text = fs::read_to_string(file).unwrap();
        for (at, line) in of_the_driver(&text).lines().enumerate() {
            let code = line.split("//").next().unwrap();
            if code.contains("fs::") && code.contains(")?") {
                bare.push(format!("{}:{}: {}", file.display(), at + 1, line.trim()));
            }
        }
    }
    assert!(
        bare.is_empty(),
        "a failure of these says the system's reason and not what was asked of which path. Ask \
         through `files`, or give the call a context of its own:\n{}",
        bare.join("\n")
    );
}

#[test]
fn what_went_wrong_is_printed_with_everything_that_caused_it() {
    let main =
        fs::read_to_string(Path::new(env!("CARGO_MANIFEST_DIR")).join("src/main.rs")).unwrap();

    assert!(
        main.contains("say(&format!(\"{problem:#}\"))"),
        "an error is said with its causes (`{{:#}}`): said plainly it says what was being done \
         and drops why it could not be"
    );
}

/// Saying something is not what the driver was asked for, so that it could not be said changes
/// nothing: `eprintln!` and `println!` end the process where they cannot write, which turns a
/// build that was placed into one that failed. What it says goes through `say`, and what it was
/// asked for through `handed_back`, where a write that failed is an error.
#[test]
fn nothing_the_driver_says_can_end_it() {
    let main =
        fs::read_to_string(Path::new(env!("CARGO_MANIFEST_DIR")).join("src/main.rs")).unwrap();
    let printing: Vec<&str> = main
        .lines()
        .filter(|line| {
            let code = line.split("//").next().unwrap();
            code.contains("println!(") || code.contains("print!(")
        })
        .collect();

    assert!(printing.is_empty(), "{printing:?}");
}
