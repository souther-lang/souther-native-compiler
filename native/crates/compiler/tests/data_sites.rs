//! Where a datum an object defines is laid out: in `data` in `lib.rs`, and nowhere else.
//!
//! A datum that holds an address the linker writes is read as a slot, and one laid out at any byte
//! leaves the address unaligned: macOS's linker warns of it at every link, and a read that says its
//! address is aligned does not check. `data` aligns every datum to a slot. A datum laid out anywhere
//! else could leave that out, which nothing in the types stops, so it is held here.

use std::fs;
use std::path::Path;

#[test]
fn every_datum_is_laid_out_by_one_function() {
    let source = Path::new(env!("CARGO_MANIFEST_DIR")).join("src");
    let mut found = Vec::new();
    for entry in fs::read_dir(&source).unwrap() {
        let path = entry.unwrap().path();
        if path.extension().is_none_or(|it| it != "rs") {
            continue;
        }
        let text = fs::read_to_string(&path).unwrap();
        for (at, line) in text.lines().enumerate() {
            if !line.trim_start().starts_with("//") && line.contains("DataDescription::new(") {
                found.push(format!(
                    "{}:{}",
                    path.file_name().unwrap().to_string_lossy(),
                    at + 1
                ));
            }
        }
    }
    assert_eq!(found.len(), 1, "a datum laid out outside `data`: {found:?}");
    assert!(found[0].starts_with("lib.rs:"), "{found:?}");
}
