//! Objects and the runtime linked into one shared library a host loads.
//!
//! The system's C compiler drives the system's linker, the way it does for every executable this
//! project's tests link. What is asked of it beyond that is two things, and both are about the
//! runtime being a static archive.
//!
//! An archive gives a link only what something already linked asks it for, and a function only a
//! host calls — taking a mark, asking a reading what it came to — is asked for by nothing in an
//! object. So every function a host calls is named to the linker as wanted, and what the archive
//! holds of them is taken whatever the objects call. Nothing else of the archive is forced in:
//! loading all of it would carry everything the Rust standard library put there into the library.
//!
//! And what the library exports is what a host calls and nothing else. The objects carry more:
//! every symbol one object built by this compiler reaches in another, every row's entry, and every
//! boundary. Those are still there to be called inside the library, and a host is not offered them.
//!
//! What the archive needs linked beside it is part of it, and written beside it when it is built
//! (`libsouther_native_runtime.link`, from the runtime's `build.rs`): [`runtime_arguments`] is the
//! one place that reads it, and everything that links the archive, this and every test, passes
//! what it answers.
//!
//! How each of those is said is the linker's, and a linker is named here only where this has been
//! run against it. Any other host is refused before anything is written, rather than handed the
//! flags of whichever linker it is not.

use crate::files;
use crate::replaced::beside;
use anyhow::{Context, Result, bail};
use std::ffi::OsString;
use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;

/// What the runtime's archive is written beside: what it needs the linker to add.
const REQUIREMENTS: &str = "libsouther_native_runtime.link";

/// The runtime's static archive, and after it what the archive needs linked with it, as arguments
/// to the C compiler that drives the linker.
///
/// The archive alone is not what the linker is handed: it carries Rust's standard library, and
/// which system libraries that reaches is the target's, so they come from the file the runtime's
/// build wrote beside it and not from a list here. Refused where that file is not there, since an
/// archive built some other way is one whose requirements nothing has said.
pub fn runtime_arguments(archive: &Path) -> Result<Vec<OsString>> {
    let beside = archive.with_file_name(REQUIREMENTS);
    let written = fs::read_to_string(&beside).with_context(|| {
        format!(
            "the runtime archive {} has no {REQUIREMENTS} beside it, which the runtime's build \
             writes with the archive: build the archive with cargo, and keep the two together",
            archive.display()
        )
    })?;
    let mut arguments = vec![archive.as_os_str().to_os_string()];
    arguments.extend(requirements(&written).map(OsString::from));
    Ok(arguments)
}

/// The arguments a requirements file says, in the order it says them: one to a line, none blank.
fn requirements(written: &str) -> impl Iterator<Item = &str> {
    written.lines().map(str::trim).filter(|it| !it.is_empty())
}

/// The list of what a library exports, handed to the linker as a file and of no use once the
/// linker has ended.
///
/// A thing of its own because it is nobody else's: it is written beside the directory a build is
/// staged in, so that directory going does not take it, and between its being written and the
/// linker ending there is more than one way out, an error handed on and a panic among them. It
/// goes when this does, on every one of them. A link that made its library asks first
/// ([`Listed::remove`]) so as to say where one that would not go was left.
struct Listed {
    at: PathBuf,
}

impl Listed {
    /// A list beside `directory`, under a name that is that directory's own, and not yet written.
    fn beside(directory: &Path) -> Listed {
        Listed {
            at: beside(directory, ".exported"),
        }
    }

    fn write(&self, contents: String) -> Result<()> {
        files::write(&self.at, contents)
    }

    /// Removes the list, answering why where it could not be. One that was never written is not
    /// there to remove, and is no failure.
    fn remove(&self) -> std::io::Result<()> {
        match fs::remove_file(&self.at) {
            Err(problem) if problem.kind() != std::io::ErrorKind::NotFound => Err(problem),
            _ => Ok(()),
        }
    }
}

impl Drop for Listed {
    fn drop(&mut self) {
        let _ = self.remove();
    }
}

/// A linker this knows how to ask for a shared library.
#[derive(Clone, Copy)]
pub(crate) enum Linker {
    /// Apple's, writing Mach-O.
    Darwin,
    /// GNU ld or one that reads its flags, writing ELF on Linux.
    Elf,
}

impl Linker {
    /// The linker of the host this runs on, where this knows it.
    pub(crate) fn of_this_host() -> Result<Linker> {
        if cfg!(target_os = "macos") {
            Ok(Linker::Darwin)
        } else if cfg!(target_os = "linux") {
            Ok(Linker::Elf)
        } else {
            bail!(
                "building a shared library for a host is not supported on {}: macOS and Linux \
                 are the hosts it has been run on",
                std::env::consts::OS
            )
        }
    }

    /// What the library is called.
    pub(crate) fn library(self) -> &'static str {
        match self {
            Linker::Darwin => "libsouther.dylib",
            Linker::Elf => "libsouther.so",
        }
    }

    /// What the linker calls a symbol a C declaration names: Mach-O writes an underscore before
    /// every one and ELF writes none.
    fn prefix(self) -> &'static str {
        match self {
            Linker::Darwin => "_",
            Linker::Elf => "",
        }
    }

    /// Links `objects` and `runtime` into a shared library at `into` exporting `exported`.
    pub(crate) fn shared_library(
        self,
        objects: &[&Path],
        runtime: &Path,
        exported: &[String],
        into: &Path,
    ) -> Result<Vec<String>> {
        let prefix = self.prefix();
        // Beside the directory the library is written into and not in it: the directory is put
        // in place whole, and a list that would not delete would be put there with it, where the
        // next build finds a file no build writes and refuses the directory.
        let listed = Listed::beside(into.parent().unwrap_or(into));
        let mut command = Command::new("cc");
        command.arg("-o").arg(into);
        match self {
            Linker::Darwin => {
                let mut list = String::new();
                for symbol in exported {
                    list.push_str(&format!("{prefix}{symbol}\n"));
                }
                listed.write(list)?;
                command
                    .arg("-dynamiclib")
                    .arg(format!(
                        "-Wl,-install_name,@rpath/{}",
                        into.file_name()
                            .expect("a library's path names a file")
                            .to_string_lossy()
                    ))
                    .arg(format!(
                        "-Wl,-exported_symbols_list,{}",
                        listed.at.display()
                    ));
            }
            Linker::Elf => {
                let mut script = String::from("{\n  global:\n");
                for symbol in exported {
                    script.push_str(&format!("    {symbol};\n"));
                }
                script.push_str("  local: *;\n};\n");
                listed.write(script)?;
                command
                    .arg("-shared")
                    .arg(format!("-Wl,--version-script={}", listed.at.display()))
                    // What the library leaves unresolved is a link that fails here, as it does for
                    // a Mach-O library, and not a load that fails in a host later.
                    .arg("-Wl,--no-undefined");
            }
        }
        for symbol in exported {
            command.arg(format!("-Wl,-u,{prefix}{symbol}"));
        }
        command.args(objects).args(runtime_arguments(runtime)?);
        let ran = command.output();
        let unlisted = listed.remove();
        let ran = ran.context("could not run cc, which links the library")?;
        // Both of what it wrote: a linker says what is wrong on the one and, some of them and
        // some of the time, on the other.
        let said = [&ran.stderr, &ran.stdout]
            .map(|it| String::from_utf8_lossy(it).trim().to_string())
            .into_iter()
            .filter(|it| !it.is_empty())
            .collect::<Vec<_>>()
            .join("\n");
        if !ran.status.success() {
            bail!(
                "the linker did not make {} ({}): {said}",
                into.display(),
                ran.status
            );
        }
        // What there is to say of a link that made the library: what the linker remarked, which
        // is a warning since it went on, and a list that is still there. Neither changes what was
        // made, and both are for whoever asked for it to read.
        let mut noted = Vec::new();
        if !said.is_empty() {
            noted.push(format!("the linker said: {said}"));
        }
        if let Err(problem) = unlisted {
            noted.push(format!(
                "the list of what the library exports is left at {}, which could not be \
                 removed: {problem}",
                listed.at.display()
            ));
        }
        Ok(noted)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// What `rustc` says a static library needs on Linux and on macOS, as it says it.
    const LINUX: &str = "-lgcc_s\n-lutil\n-lrt\n-lpthread\n-lm\n-ldl\n-lc\n";
    const MACOS: &str = "-lSystem\n-lc\n-lm\n";

    #[test]
    fn what_a_requirements_file_says_is_passed_in_its_order() {
        let said: Vec<&str> = requirements(LINUX).collect();
        assert_eq!(
            said,
            [
                "-lgcc_s",
                "-lutil",
                "-lrt",
                "-lpthread",
                "-lm",
                "-ldl",
                "-lc"
            ]
        );
        assert_eq!(requirements(MACOS).count(), 3);
        assert_eq!(requirements("\n  \n-lm \n").collect::<Vec<_>>(), ["-lm"]);
    }

    #[test]
    fn the_archive_is_first_and_what_it_needs_follows_it() {
        let beside = tempfile::tempdir().unwrap();
        let archive = beside.path().join("libsouther_native_runtime.a");
        fs::write(beside.path().join(REQUIREMENTS), LINUX).unwrap();

        let arguments = runtime_arguments(&archive).unwrap();

        assert_eq!(arguments[0], archive.as_os_str().to_os_string());
        assert_eq!(arguments[1..].len(), 7);
        assert_eq!(arguments.last().unwrap(), "-lc");
    }

    /// An archive with nothing said of what it needs is refused as that, naming the file, and not
    /// linked as though it needed nothing.
    #[test]
    fn an_archive_with_no_requirements_beside_it_is_refused() {
        let beside = tempfile::tempdir().unwrap();
        let refused = runtime_arguments(&beside.path().join("libsouther_native_runtime.a"))
            .expect_err("no requirements said");
        assert!(refused.to_string().contains(REQUIREMENTS), "{refused}");
    }

    /// The list a link writes for the linker goes with the link however it ends, a link that
    /// never came to run its linker among them. It stands beside the directory the library is
    /// staged in, which going does not take it.
    #[test]
    fn a_link_that_ends_before_its_linker_runs_leaves_no_list_behind() {
        let into = tempfile::tempdir().unwrap();
        let staging = into.path().join(".built.writing-1-10");
        fs::create_dir(&staging).unwrap();
        let unsaid = into.path().join("libsouther_native_runtime.a");

        let refused = Linker::of_this_host()
            .unwrap()
            .shared_library(
                &[],
                &unsaid,
                &["souther_abi_generation".to_string()],
                &staging.join("libsouther.so"),
            )
            .expect_err("an archive with no requirements said beside it");

        assert!(refused.to_string().contains(REQUIREMENTS), "{refused}");
        let left: Vec<_> = fs::read_dir(into.path())
            .unwrap()
            .map(|it| it.unwrap().file_name())
            .collect();
        assert_eq!(left, [".built.writing-1-10"], "what the link left beside");
    }
}
