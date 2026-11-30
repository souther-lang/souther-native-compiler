//! The file system, asked so that what it refuses says what was being asked of which path.
//!
//! What the system says of a call that failed is the reason and nothing of the call: "No such file
//! or directory (os error 2)" is the whole of it, for an object named with `--with` that is not
//! there as for a directory that could not be made. Whoever reads it was not there when it was
//! asked, so each call says what it was doing and to what, and the system's reason is what caused
//! that. A call written with a bare `?` in this crate is refused by a test (`tests/said.rs`), so
//! the next one written is written here or says the same itself.

use anyhow::{Context, Result};
use std::fs;
use std::path::Path;

/// The bytes of the file at `path`.
pub(crate) fn read(path: &Path) -> Result<Vec<u8>> {
    fs::read(path).with_context(|| format!("could not read {}", path.display()))
}

/// Writes `contents` as the file at `path`.
pub(crate) fn write(path: &Path, contents: impl AsRef<[u8]>) -> Result<()> {
    fs::write(path, contents).with_context(|| format!("could not write {}", path.display()))
}

/// The names of what the directory at `path` holds.
pub(crate) fn names_in(path: &Path) -> Result<Vec<std::ffi::OsString>> {
    let listing = || format!("could not list what {} holds", path.display());
    fs::read_dir(path)
        .with_context(listing)?
        .map(|entry| Ok(entry.with_context(listing)?.file_name()))
        .collect()
}

/// Makes the directory at `path`, and every directory above it that is not there.
pub(crate) fn make_all(path: &Path) -> Result<()> {
    fs::create_dir_all(path)
        .with_context(|| format!("could not make the directory {}", path.display()))
}

/// Makes the directory at `path`, which is not to be there yet.
pub(crate) fn make(path: &Path) -> Result<()> {
    fs::create_dir(path).with_context(|| format!("could not make the directory {}", path.display()))
}

/// Removes the file at `path`.
pub(crate) fn remove(path: &Path) -> Result<()> {
    fs::remove_file(path).with_context(|| format!("could not remove {}", path.display()))
}

/// Removes the directory at `path` and everything it holds.
pub(crate) fn remove_all(path: &Path) -> Result<()> {
    fs::remove_dir_all(path)
        .with_context(|| format!("could not remove the directory {}", path.display()))
}
