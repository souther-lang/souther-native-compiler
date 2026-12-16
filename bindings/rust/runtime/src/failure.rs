//! What a call into a library comes to where it answers no value.

use std::any::Any;
use std::fmt;

/// What a function of the library answers: whether it answered, and why not.
pub type Status = u32;

/// What a host implementation answers in place of a value, and what a call it was reached from
/// then answers ([`Failure::Host`]).
pub type HostError = Box<dyn std::error::Error + Send + Sync + 'static>;

/// What each status a library answers is, by the names its manifest gives them.
#[derive(Debug, Clone, Copy)]
pub struct Statuses {
    answered: Status,
    unbound: Status,
    protocol_violation: Status,
    host_exception: Status,
    run_no_room: Status,
    duplicate_key: Status,
    no_place: Status,
    named: &'static [(&'static str, Status)],
}

/// The least of the statuses the ABI keeps for what no Souther computation answers. Every number a
/// language abort is given is below it, so a status from here up that this crate does not know is
/// no abort, whatever the manifest calls it.
const RESERVED_FROM: Status = 0x7fff_fff0;

impl Statuses {
    /// The statuses `named` names, as a manifest says them.
    ///
    /// A manifest of this ABI generation names every status the library can answer: `ANSWERED`,
    /// every abort the language gives a reason for, the host statuses, `RUN_NO_ROOM` and
    /// `HOST_ADMISSION_DUPLICATE_KEY`. The ones
    /// a host tells apart, and `REQUIRED_FORM_HAS_NO_PLACE`, which this crate answers itself where
    /// text it hands over has no place as a `String`, are asked for here, so a table that lacks
    /// one is refused where the library is loaded and never met in a call.
    ///
    /// # Errors
    ///
    /// [`UnnamedStatus`] where one of those is not among them.
    pub fn new(named: &'static [(&'static str, Status)]) -> Result<Self, UnnamedStatus> {
        let of = |name: &'static str| {
            named
                .iter()
                .find(|(it, _)| *it == name)
                .map(|(_, status)| *status)
                .ok_or(UnnamedStatus(name))
        };
        Ok(Statuses {
            answered: of("ANSWERED")?,
            unbound: of("INJECTION_UNBOUND")?,
            protocol_violation: of("INJECTION_PROTOCOL_VIOLATION")?,
            host_exception: of("HOST_EXCEPTION")?,
            run_no_room: of("RUN_NO_ROOM")?,
            duplicate_key: of("HOST_ADMISSION_DUPLICATE_KEY")?,
            no_place: of("REQUIRED_FORM_HAS_NO_PLACE")?,
            named,
        })
    }

    /// What a host implementation that failed answers the library.
    pub fn host_exception(&self) -> Status {
        self.host_exception
    }

    /// [`Failure::Abort`] for `REQUIRED_FORM_HAS_NO_PLACE`, the status a library answers where
    /// text a host hands it has no place as a `String` (spec §what-a-string-holds) — what
    /// `souther_string_of_utf8` and `Words::string` answer `false`/`Err` for, in place of a raw
    /// status number that call site would otherwise have to name by hand.
    pub fn no_place(&self) -> Failure {
        Failure::Abort(Abort {
            status: self.no_place,
            name: "REQUIRED_FORM_HAS_NO_PLACE",
        })
    }

    /// What a host implementation that answered answers the library.
    pub fn answered_status(&self) -> Status {
        self.answered
    }

    /// What a call that answered `status` comes to, where a host implementation it called back
    /// left `caught`: a panic raised again, and a failure answered, whatever the status.
    ///
    /// A `caught` failure a generated `implemented` closure raised is boxed as a
    /// [`CallbackFailure`], never a bare [`HostError`] or [`Failure`], because which of the two
    /// happened cannot be told apart by the payload's type alone — a host implementation may
    /// legitimately answer a `Failure` as its own error. Where it downcasts to one,
    /// [`CallbackFailure::Host`] answers [`Failure::Host`] and [`CallbackFailure::Crossing`]
    /// unwraps straight to the `Failure` it holds — most often `Failure::Abort` where crossing a
    /// `String` found no place (souther-native-compiler#109), or `Failure::Foreign` where a handle
    /// crossed from another runtime — rather than doubly wrapping it as a `Failure::Host` of a
    /// `Failure`: the crossing failed, not the implementation, and a caller matching on
    /// `Failure::Abort` needs the same shape a direct call into the library would answer for the
    /// same reason. A `caught` that does not downcast to `CallbackFailure` at all — anything not
    /// produced through this generated shape — answers `Failure::Host` unchanged, as before.
    ///
    /// # Panics
    ///
    /// Where `status` is one the manifest does not name, or one of the statuses the ABI keeps for
    /// what no computation answers that this crate does not know. The manifest names every status
    /// the library can answer, and the surface it was linked beside is the one the binding was
    /// generated from, so either is the library answering what it says it never does, and not a
    /// reason a computation ended: a status is an [`Abort`] only where it is a language abort's
    /// number, and never by being none of the others.
    pub(crate) fn answered(&self, status: Status, caught: Option<Caught>) -> Result<(), Failure> {
        if let Some(caught) = caught {
            return Err(match caught.raised().downcast::<CallbackFailure>() {
                Ok(callback) => match *callback {
                    CallbackFailure::Host(error) => Failure::Host(error),
                    CallbackFailure::Crossing(failure) => failure,
                },
                Err(raised) => Failure::Host(raised),
            });
        }
        match status {
            it if it == self.answered => Ok(()),
            it if it == self.host_exception => Err(Failure::ProtocolViolation),
            it if it == self.protocol_violation => Err(Failure::ProtocolViolation),
            it if it == self.unbound => Err(Failure::Unbound),
            it if it == self.run_no_room => Err(Failure::RunNoRoom),
            it if it == self.duplicate_key => Err(Failure::DuplicateKey),
            it if it >= RESERVED_FROM => {
                panic!("the library answered a reserved status {it} this crate does not know")
            }
            it => {
                let name = self
                    .named
                    .iter()
                    .find(|(_, status)| *status == it)
                    .map(|(name, _)| *name)
                    .unwrap_or_else(|| {
                        panic!("the library answered a status {it} its manifest does not name")
                    });
                Err(Failure::Abort(Abort { status: it, name }))
            }
        }
    }
}

/// A status a host has to tell apart that a manifest does not name.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct UnnamedStatus(pub &'static str);

impl fmt::Display for UnnamedStatus {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "the library numbers no status {}", self.0)
    }
}

impl std::error::Error for UnnamedStatus {}

/// Why a call into a library answered no value.
#[derive(Debug)]
pub enum Failure {
    /// The computation ended without one, for the reason the library numbers.
    Abort(Abort),
    /// A host implementation it called back answered a failure of its own, which this is.
    Host(HostError),
    /// A behavior was reached through a requirement it was handed nothing for.
    Unbound,
    /// A host implementation answered what it may not, or said it failed and nothing was kept.
    ProtocolViolation,
    /// A value, a function value or what stands for a required behavior that another library's
    /// runtime made was handed to this one's, and the call was not made.
    Foreign,
    /// The run had no room for the working width an exact answer is worked out at. It is the
    /// run's own limit and not a reason the language gives: the answer exists, and the library had
    /// no room to work it out. Only the call that answered it is over: the scopes open around it
    /// stay open, what was made in them stays good, and the next call is made as any other.
    RunNoRoom,
    /// A map handed to the library, or answered to it by a host implementation, holds two keys
    /// the model's equality holds one, which no map of the model is. Nothing was run over the
    /// value, and only the call is over, as for [`Failure::RunNoRoom`]. Two keys a host's map had
    /// already made one are not seen.
    DuplicateKey,
}

impl fmt::Display for Failure {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Failure::Abort(abort) => write!(f, "{abort}"),
            Failure::Host(failure) => write!(f, "a host implementation failed: {failure}"),
            Failure::Unbound => {
                f.write_str("a behavior was reached through a requirement nothing was handed for")
            }
            Failure::ProtocolViolation => f.write_str(
                "a host implementation answered something other than a value or a failure",
            ),
            Failure::Foreign => f.write_str(
                "what another library made was handed to a call into this one, which was not made",
            ),
            Failure::RunNoRoom => f.write_str(
                "the run had no room for the working width an exact answer is worked out at",
            ),
            Failure::DuplicateKey => {
                f.write_str("a map handed over holds two keys the model holds equal")
            }
        }
    }
}

impl std::error::Error for Failure {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        match self {
            Failure::Host(failure) => Some(failure.as_ref()),
            _ => None,
        }
    }
}

/// Why a generated callback — `implemented`'s closure, over a host implementation's own answer or
/// a function value's — answered no value: the host implementation's own error, or a [`Failure`]
/// a generated argument or answer conversion raised crossing back into the library.
///
/// A callback is generated as `Result<(), HostError>`, and [`Failure`] is itself a public
/// [`std::error::Error`], so a host implementation may legitimately answer a `Failure` as its own
/// error: which of the two happened is not a question a payload's type alone can answer. Generated
/// code boxes each explicitly as this instead — the host implementation's own error as
/// [`CallbackFailure::Host`], the one a crossing back into the library raised (a generated
/// argument or answer conversion's own `?`, `library.words.string` and a declared type's
/// `__word` among them) as [`CallbackFailure::Crossing`] — so [`Statuses::answered`] can tell them
/// apart by which variant it downcasts to rather than by inspecting what it holds
/// (souther-native-compiler#109).
#[derive(Debug)]
pub enum CallbackFailure {
    /// The host implementation's own error.
    Host(HostError),
    /// A [`Failure`] a crossing back into the library raised, and not the implementation's own.
    Crossing(Failure),
}

impl fmt::Display for CallbackFailure {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            CallbackFailure::Host(error) => write!(f, "a host implementation failed: {error}"),
            CallbackFailure::Crossing(failure) => {
                write!(f, "a crossing back into the library failed: {failure}")
            }
        }
    }
}

impl std::error::Error for CallbackFailure {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        match self {
            CallbackFailure::Host(error) => Some(error.as_ref()),
            CallbackFailure::Crossing(failure) => Some(failure),
        }
    }
}

/// Runs `f`, the crossing of a host implementation's answer back into the library, boxing a
/// `Failure` it raises as [`CallbackFailure::Crossing`] rather than propagating it with `?`
/// straight into the surrounding callback's `Result<(), HostError>`: that would leave `answered`
/// unable to tell it apart from the implementation's own error the same way it can't tell a
/// `Failure` a host chose as its own error apart from one a crossing raised
/// (souther-native-compiler#109).
///
/// Generated code calls this rather than declaring and calling its own closure inline, which
/// `clippy::redundant_closure_call` refuses: `f` is genuinely handed to something else here, a
/// helper of the protocol between generated code and this crate, and not a closure declared only
/// to be called where it stands.
///
/// # Errors
///
/// Whatever `f` answers, boxed as [`CallbackFailure::Crossing`].
pub fn crossing(f: impl FnOnce() -> Result<(), Failure>) -> Result<(), HostError> {
    f().map_err(|failure| Box::new(CallbackFailure::Crossing(failure)) as HostError)
}

/// A computation that ended without a value: the status, and the name the library gives it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Abort {
    status: Status,
    name: &'static str,
}

impl Abort {
    /// The status the library answered.
    pub fn status(&self) -> Status {
        self.status
    }

    /// What the library calls it (`INVARIANT_NOT_HELD`, `DIVISION_BY_ZERO`, ...): the manifest
    /// names every status, so every `Abort` has a name.
    pub fn name(&self) -> &'static str {
        self.name
    }
}

impl fmt::Display for Abort {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "the computation ended with {}", self.name)
    }
}

/// What a host implementation left for the call it was reached from.
pub(crate) enum Caught {
    Panicked(Box<dyn Any + Send>),
    Failed(HostError),
}

#[cfg(test)]
mod tests {
    use super::*;

    const BASE: &[(&str, Status)] = &[
        ("ANSWERED", 0),
        ("INJECTION_UNBOUND", 1),
        ("INJECTION_PROTOCOL_VIOLATION", 2),
        ("HOST_EXCEPTION", 3),
        ("RUN_NO_ROOM", 4),
        ("HOST_ADMISSION_DUPLICATE_KEY", 0x7fff_fffa),
        ("REQUIRED_FORM_HAS_NO_PLACE", 7),
    ];

    /// `crossing` boxes what `f` raises as `CallbackFailure::Crossing`, downcastable back out
    /// exactly as `answered` downcasts a caught one — the two ends of the same protocol, tested
    /// without a loaded library.
    #[test]
    fn crossing_boxes_a_raised_failure_as_callback_failure_crossing() {
        let statuses = Statuses::new(BASE).unwrap();
        let no_place = statuses.no_place();
        let boxed = crossing(|| Err(no_place)).unwrap_err();
        let Ok(callback) = boxed.downcast::<CallbackFailure>() else {
            panic!("crossing boxes what f raises as CallbackFailure");
        };
        let CallbackFailure::Crossing(Failure::Abort(abort)) = *callback else {
            panic!("expected CallbackFailure::Crossing(Failure::Abort(..))");
        };
        assert_eq!(abort.name(), "REQUIRED_FORM_HAS_NO_PLACE");
    }

    /// `crossing` answers `Ok(())` unchanged where `f` does.
    #[test]
    fn crossing_of_a_success_is_ok() {
        assert!(crossing(|| Ok(())).is_ok());
    }

    /// `no_place` reads the manifest's own number for `REQUIRED_FORM_HAS_NO_PLACE` and names it,
    /// rather than a number this binding picks: two libraries that number their statuses
    /// differently still answer the same `Abort` name for the same reason
    /// (souther-native-compiler#109).
    #[test]
    fn no_place_is_the_manifests_own_status_named() {
        let statuses = Statuses::new(BASE).unwrap();
        let Failure::Abort(abort) = statuses.no_place() else {
            panic!("no_place answers an Abort");
        };
        assert_eq!(abort.status(), 7);
        assert_eq!(abort.name(), "REQUIRED_FORM_HAS_NO_PLACE");
    }

    /// A `Failure` a generated argument or answer conversion raised with `?` inside a host
    /// implementation's callback — `Words::string` answering `Err(Failure::Abort(..))` where an
    /// injected behavior's own answer has no place as a `String`, most concretely — crosses the
    /// callback boundary boxed as `CallbackFailure::Crossing`. `answered` unwraps it back to the
    /// original `Failure` rather than wrapping it again as `Failure::Host`: the crossing failed,
    /// not the implementation, and a caller matching on `Failure::Abort` has to see the same shape
    /// here as it would calling directly (souther-native-compiler#109).
    #[test]
    fn a_crossing_failure_caught_across_a_callback_is_unwrapped_and_not_doubly_wrapped() {
        let statuses = Statuses::new(BASE).unwrap();
        let no_place = statuses.no_place();
        let caught = Caught::Failed(Box::new(CallbackFailure::Crossing(no_place)));
        let answered = statuses.answered(0, Some(caught));
        let Err(Failure::Abort(abort)) = answered else {
            panic!("expected Failure::Abort straight through, got {answered:?}");
        };
        assert_eq!(abort.name(), "REQUIRED_FORM_HAS_NO_PLACE");
    }

    /// The case a type-based downcast to `Failure` cannot tell apart from the one above: a host
    /// implementation legitimately answering a `Failure` as its own error — `Failure` is a public
    /// `Error`, so nothing stops a host from reusing it. Boxed as `CallbackFailure::Host` (what
    /// generated code does for the implementation's own `Result`, never `CallbackFailure::Crossing`,
    /// regardless of what the error's own type happens to be), this answers `Failure::Host`
    /// wrapping the original `Failure` — never unwrapped as if the crossing itself had failed.
    /// Provenance is which variant of `CallbackFailure` generated code chose at the point the error
    /// was boxed, not something inferred from the payload afterward (souther-native-compiler#109).
    #[test]
    fn a_hosts_own_failure_shaped_error_still_answers_failure_host() {
        let statuses = Statuses::new(BASE).unwrap();
        let no_place = statuses.no_place();
        let caught = Caught::Failed(Box::new(CallbackFailure::Host(Box::new(no_place))));
        let answered = statuses.answered(0, Some(caught));
        let Err(Failure::Host(host)) = answered else {
            panic!("expected Failure::Host wrapping the host's own Failure, got {answered:?}");
        };
        assert!(
            host.downcast::<Failure>().is_ok(),
            "the host's own Failure survives inside it"
        );
    }

    /// A host implementation's own error that was never boxed as a `CallbackFailure` at all —
    /// reaching `answered` this way only through a `Caught` no generated code produced — still
    /// answers `Failure::Host`, the same fallback `answered` already gave every `caught` before
    /// `CallbackFailure` existed.
    #[test]
    fn an_error_that_is_not_a_callback_failure_still_answers_failure_host() {
        let statuses = Statuses::new(BASE).unwrap();
        #[derive(Debug)]
        struct Mine;
        impl std::fmt::Display for Mine {
            fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                f.write_str("mine")
            }
        }
        impl std::error::Error for Mine {}
        let caught = Caught::Failed(Box::new(Mine));
        let answered = statuses.answered(0, Some(caught));
        assert!(matches!(answered, Err(Failure::Host(_))), "{answered:?}");
    }

    /// `RUN_NO_ROOM` is read by the manifest's own number and answers `Failure::RunNoRoom`, not an
    /// `Abort`; a manifest that does not name it is not one of a library of this generation, and is
    /// refused as `UnnamedStatus`.
    #[test]
    fn run_no_room_is_the_manifests_own_status_and_is_not_an_abort() {
        let statuses = Statuses::new(BASE).unwrap();
        assert!(matches!(
            statuses.answered(4, None),
            Err(Failure::RunNoRoom)
        ));
        assert_eq!(
            Statuses::new(&BASE[..4]).err(),
            Some(UnnamedStatus("RUN_NO_ROOM"))
        );
    }

    /// A table that does not name `REQUIRED_FORM_HAS_NO_PLACE` is not a manifest of this
    /// generation, which names every abort the language gives, and is refused where it is read
    /// rather than where a `String` is first found to have no place.
    #[test]
    fn a_table_without_no_place_is_refused() {
        assert_eq!(
            Statuses::new(&BASE[..6]).err(),
            Some(UnnamedStatus("REQUIRED_FORM_HAS_NO_PLACE"))
        );
    }

    /// A map refused for two keys the model holds equal answers `Failure::DuplicateKey`, by the
    /// manifest's own number: no `Abort`, which it is not, and not the host's failure or a broken
    /// protocol. A table that does not name it is refused where it is read.
    #[test]
    fn a_duplicate_key_is_the_manifests_own_status_and_is_not_an_abort() {
        let statuses = Statuses::new(BASE).unwrap();
        assert!(matches!(
            statuses.answered(0x7fff_fffa, None),
            Err(Failure::DuplicateKey)
        ));
        assert_eq!(
            Statuses::new(&BASE[..5]).err(),
            Some(UnnamedStatus("HOST_ADMISSION_DUPLICATE_KEY"))
        );
    }

    /// A status the ABI keeps for what no computation answers is never taken for an `Abort`, even
    /// where the manifest names it: a reserved status this crate does not know panics.
    #[test]
    fn a_reserved_status_this_crate_does_not_know_is_no_abort() {
        const NAMING: &[(&str, Status)] = &[
            ("ANSWERED", 0),
            ("INJECTION_UNBOUND", 1),
            ("INJECTION_PROTOCOL_VIOLATION", 2),
            ("HOST_EXCEPTION", 3),
            ("RUN_NO_ROOM", 4),
            ("HOST_ADMISSION_DUPLICATE_KEY", 0x7fff_fffa),
            ("REQUIRED_FORM_HAS_NO_PLACE", 7),
            ("SOMETHING_LATER", 0x7fff_fff9),
        ];
        let statuses = Statuses::new(NAMING).unwrap();
        let answered = std::panic::catch_unwind(|| statuses.answered(0x7fff_fff9, None));
        assert!(answered.is_err(), "answered {answered:?}");
    }

    /// A status the manifest does not name is the library breaking its manifest, and `answered`
    /// panics on it rather than taking it for an `Abort` it cannot name.
    #[test]
    fn a_status_the_manifest_does_not_name_panics() {
        let statuses = Statuses::new(BASE).unwrap();
        let answered = std::panic::catch_unwind(|| statuses.answered(77, None));
        let Err(raised) = answered else {
            panic!("answered {answered:?}");
        };
        assert_eq!(
            raised.downcast_ref::<String>().map(String::as_str),
            Some("the library answered a status 77 its manifest does not name")
        );
    }
}
