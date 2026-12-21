//! Saying something is not what a run was asked for, so that it could not be said changes
//! nothing. `eprintln!` and `println!` panic where they cannot write, which in a guard's `drop`
//! drops the answer the run made, or aborts a thread already unwinding. What this crate says goes
//! to `writeln!` on standard error, whose failure is let go.

use std::fs;
use std::path::{Path, PathBuf};

/// Every Rust file of the crate's own sources.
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

#[test]
fn nothing_the_runtime_says_can_panic() {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("src");
    let mut files = Vec::new();
    sources(&root, &mut files);
    assert!(
        !files.is_empty(),
        "the crate's sources are read from {root:?}"
    );

    let mut printing = Vec::new();
    for file in &files {
        let text = fs::read_to_string(file).unwrap();
        for (at, line) in text.lines().enumerate() {
            let code = line.split("//").next().unwrap();
            if code.contains("println!(") || code.contains("print!(") {
                printing.push(format!("{}:{}: {}", file.display(), at + 1, line.trim()));
            }
        }
    }
    assert!(printing.is_empty(), "{}", printing.join("\n"));
}
