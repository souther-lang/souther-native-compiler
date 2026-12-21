//! A directory that is what one build wrote, and nothing else.
//!
//! What a build hands a host is five files read together: the header and the declarations name the
//! functions the library exports, and the manifest describes them. Written one after another into
//! where the last build's stand, a build that failed part of the way (a module carried twice, a
//! link refused) would leave this build's object and manifest beside the last one's library. So a
//! build is written beside where it goes and put in place whole once everything in it is written,
//! and what it replaces has to be a build's own: a directory holding anything else is refused
//! rather than deleted.

use crate::files;
use anyhow::{Context, Result, bail};
use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

/// `path` with `suffix` after its whole name: a path beside it that is this one's own, where
/// replacing the name's last part would give two paths that differ only there the same one.
pub(crate) fn beside(path: &Path, suffix: &str) -> PathBuf {
    let mut name = path.as_os_str().to_owned();
    name.push(suffix);
    PathBuf::from(name)
}

/// A build put in place.
pub(crate) struct Placed {
    /// What was written, as it stands under the target.
    pub(crate) at: Vec<PathBuf>,
    /// What the build replaced and could not remove, said for whoever asked for the build:
    /// nothing of what was placed turns on it.
    pub(crate) left: Option<String>,
}

/// Where a build bound for `target` is written before it is put there.
pub(crate) struct Replacing {
    target: PathBuf,
    staging: PathBuf,
}

impl Replacing {
    /// Staging beside `target`, which may hold nothing but `owned`, the files a build writes.
    pub(crate) fn beside(target: &Path, owned: &[&str]) -> Result<Replacing> {
        if target.exists() {
            for name in files::names_in(target)? {
                if !owned.iter().any(|it| name == *it) {
                    bail!(
                        "{} holds {}, which no build writes, and a build replaces the directory \
                         it is written to whole",
                        target.display(),
                        name.to_string_lossy()
                    );
                }
            }
        }
        let parent = match target.parent() {
            Some(parent) if !parent.as_os_str().is_empty() => parent.to_path_buf(),
            _ => PathBuf::from("."),
        };
        files::make_all(&parent)?;
        let staging = parent.join(format!(
            ".{}.writing-{}-{}",
            target
                .file_name()
                .context("a build is written to a directory with a name")?
                .to_string_lossy(),
            std::process::id(),
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map_or(0, |it| it.as_nanos())
        ));
        files::make(&staging)?;
        Ok(Replacing {
            target: target.to_path_buf(),
            staging,
        })
    }

    /// Where what is written goes until it is put in place.
    pub(crate) fn staging(&self) -> &Path {
        &self.staging
    }

    /// Puts what was written in place of what was there, answering `written` as it then stands.
    ///
    /// The build is placed once the staging directory stands under the target's name, and that
    /// is what this answers for. What it replaced is removed after, and a build that could not
    /// remove it is still placed: it says what it left ([`Placed::left`]) and answers what it
    /// placed. Where it is not placed, nothing written is left beside the target, and why it was
    /// not is what is answered, with what could not be put back said beside it and never in its
    /// place.
    pub(crate) fn commit(self, written: &[&Path]) -> Result<Placed> {
        self.placing(written)
    }

    fn placing(&self, written: &[&Path]) -> Result<Placed> {
        let at = written
            .iter()
            .map(|it| {
                it.strip_prefix(&self.staging)
                    .map(|name| self.target.join(name))
                    .context("what a build writes is written where it is staged")
            })
            .collect::<Result<Vec<_>>>()?;
        if !self.target.exists() {
            fs::rename(&self.staging, &self.target)
                .with_context(|| format!("could not put the build at {}", self.target.display()))?;
            return Ok(Placed { at, left: None });
        }
        // Named after this build's own staging, whole: a name made by swapping the staging
        // name's last part would be the same for every build of the target, and one left behind
        // once would be in the way of every build after it.
        let former = beside(&self.staging, ".former");
        fs::rename(&self.target, &former).with_context(|| {
            format!(
                "could not move what {} held out of the way",
                self.target.display()
            )
        })?;
        if let Err(problem) = fs::rename(&self.staging, &self.target) {
            let problem = anyhow::Error::new(problem).context(format!(
                "could not put the build at {}",
                self.target.display()
            ));
            return Err(match fs::rename(&former, &self.target) {
                Ok(()) => problem,
                Err(unrestored) => problem.context(format!(
                    "what {} held could not be put back ({unrestored}), and is at {}",
                    self.target.display(),
                    former.display()
                )),
            });
        }
        let left = fs::remove_dir_all(&former).err().map(|problem| {
            format!(
                "what {} held before is left at {}, which could not be removed: {problem}",
                self.target.display(),
                former.display()
            )
        });
        Ok(Placed { at, left })
    }

    /// Drops what was written, where it is not to be put in place.
    pub(crate) fn abandon(self) {}
}

/// What was written and not put in place goes with what was writing it, however that ended: a
/// build abandoned, one that could not be placed, and one that panicked on the way. Once a build
/// is placed the staging directory is the target and there is nothing here to remove. A staging
/// directory that will not go is left, and said by nobody: this runs where a failure is already
/// being said, and is not to take its place.
impl Drop for Replacing {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.staging);
    }
}

#[cfg(all(test, unix))]
mod tests {
    use super::*;
    use std::os::unix::fs::PermissionsExt;
    use tempfile::tempdir;

    /// A build written into `target` holding one file, `souther.o`, saying `content`.
    fn placed(target: &Path, content: &str) -> Placed {
        let replacing = Replacing::beside(target, &["souther.o", "kept"]).unwrap();
        let object = replacing.staging().join("souther.o");
        fs::write(&object, content).unwrap();
        replacing.commit(&[&object]).unwrap()
    }

    /// A build is placed once it stands under the target's name. What it replaced is removed
    /// after, and one that will not go is said and changes nothing of what was placed: not this
    /// build, and not the next one of the same target, which what was left is not in the way of.
    #[test]
    fn what_a_build_replaced_and_could_not_remove_is_said_and_the_build_stands() {
        let into = tempdir().unwrap();
        let target = into.path().join("built");
        placed(&target, "first");
        // What the first build holds cannot be removed: a directory in it that nothing may be
        // taken out of. It can still be moved aside, which is what a build does with it first.
        let kept = target.join("kept");
        fs::create_dir(&kept).unwrap();
        fs::write(kept.join("held"), "held").unwrap();
        fs::set_permissions(&kept, fs::Permissions::from_mode(0o555)).unwrap();
        // Asked of the system and not assumed: whoever may do anything, root in a container, is
        // not held to the permissions, and there the directory can be removed after all. What
        // this test asks about cannot be brought about that way there, so it asks nothing, where
        // it would otherwise fail for a reason that is the machine's.
        if fs::write(kept.join("probe"), "").is_ok() {
            eprintln!("skipped: permissions do not keep this user from removing a directory");
            return;
        }

        let second = placed(&target, "second");
        let third = placed(&target, "third");

        let left = second.left.expect("what could not be removed is said");
        assert!(left.contains("could not be removed"), "{left}");
        assert_eq!(second.at, vec![target.join("souther.o")]);
        assert_eq!(third.left, None, "what the second build held was removed");
        assert_eq!(
            fs::read_to_string(target.join("souther.o")).unwrap(),
            "third"
        );

        // Let go of what the test made undeletable, so its directory can be removed.
        for entry in fs::read_dir(into.path()).unwrap() {
            let held = entry.unwrap().path().join("kept");
            if held.exists() {
                fs::set_permissions(&held, fs::Permissions::from_mode(0o755)).unwrap();
            }
        }
    }

    /// A path beside another is that one's own, where swapping the last part of a name gives
    /// every build of one target the same path.
    #[test]
    fn a_path_beside_another_keeps_its_whole_name() {
        let first = beside(Path::new(".built.writing-1-10"), ".former");
        let second = beside(Path::new(".built.writing-2-20"), ".former");

        assert_eq!(first, Path::new(".built.writing-1-10.former"));
        assert_ne!(first, second);
    }
}
