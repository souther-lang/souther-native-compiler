//! A library as a shared library a process loaded, and the runtime's own functions in it.

use crate::decimal::Decimal;
use crate::failure::{Failure, Statuses, UnnamedStatus};
use crate::run::{Loaded, Run, Runtime, ScopeCloseFn, ScopeOpenFn};
use crate::temporal::{Date, DateTime, Instant, Time};
use std::collections::HashMap;
use std::fmt;
use std::path::{Path, PathBuf};
use std::ptr::NonNull;
use std::sync::{Mutex, PoisonError};

/// The ABI generation this crate calls a library as, which [`NativeLibrary::load`] asks a library
/// for before anything else and refuses any other of. The rooms `bound.rs` lays out are this
/// generation's.
pub const ABI_GENERATION: u32 = 17;

/// The one function every generation has and none changes, asked before any other.
const GENERATION_QUERY: &str = "souther_abi_generation";
type GenerationQuery = unsafe extern "C" fn() -> u32;

/// `void souther_surface_fingerprint(uint8_t *out)`: which manifest and declarations the library
/// was linked beside, as the 32 bytes of their digest, asked once the generation is this crate's.
const SURFACE_QUERY: &str = "souther_surface_fingerprint";
type SurfaceQuery = unsafe extern "C" fn(*mut u8);

/// How many bytes a surface is: a SHA-256 digest.
pub const SURFACE_LENGTH: usize = 32;

/// `void souther_release(void)`: what the library keeps beyond any scope is dropped, before the
/// library is unloaded.
pub(crate) type ReleaseFn = unsafe extern "C" fn();

/// How many [`NativeLibrary`]s hold each library this process has loaded, by the address of its
/// `souther_release`.
///
/// A loader hands the same library back for every load of one file and unloads it when the last of
/// them is closed, so two loads of it share what it keeps beyond any scope: what one release drops
/// is what a call through the other may be reading on another thread. The library is released only
/// where the last that holds it lets it go, which is where it is unloaded. The lock is held across
/// that release, so a load counted after it finds nothing dropped under it.
static HOLDING: Mutex<Option<HashMap<usize, usize>>> = Mutex::new(None);

/// One word the library hands over or is handed that is an address: a value, a string, a list and
/// the rest, which only the library reads behind.
pub type Word = *const u8;

/// A shared library a Souther library was built into, loaded by path, and its functions looked up
/// through it and no other.
///
/// Every Souther library exports the same runtime functions and names its behaviors without
/// naming the library, so two loaded into one process would be told apart by nothing a link could
/// say. Each is reached through its own handle here instead, as the PHP runtime reaches each
/// through its own FFI handle.
///
/// It owns its load of the library: what the library keeps beyond any scope is dropped when the
/// last load of it in the process is (`souther_release`), and then the library is unloaded.
pub struct NativeLibrary {
    library: libloading::Library,
    path: PathBuf,
    release: ReleaseFn,
}

impl NativeLibrary {
    /// The library at `path`, which a binding generated with `surface` calls.
    ///
    /// # Safety
    ///
    /// Loading a library runs what it runs when it is loaded, and every function looked up in it
    /// is called as what its binding says it is: `path` is a library built by souther-native-
    /// compiler. That it was built from the program the binding was generated from is held here,
    /// by the surface it says; a library that says a surface it was not built with is not one.
    ///
    /// # Errors
    ///
    /// [`LoadError::Open`] where the loader has no library there, and [`LoadError::Generation`]
    /// where it is not of [`ABI_GENERATION`]: asked of the library before any other function of
    /// it is looked up, by the one query every generation has (`souther_abi_generation`).
    /// [`LoadError::Surface`] where it was linked beside another manifest and declarations than
    /// `surface` is the digest of, asked next (`souther_surface_fingerprint`), before anything of
    /// the library is held or called. [`LoadError::Missing`] where it has no
    /// `souther_surface_fingerprint` or no `souther_release`.
    pub unsafe fn load(
        path: impl AsRef<Path>,
        surface: &[u8; SURFACE_LENGTH],
    ) -> Result<Self, LoadError> {
        let path = path.as_ref().to_path_buf();
        // SAFETY: what the caller says.
        let library = match unsafe { libloading::Library::new(&path) } {
            Ok(library) => library,
            Err(reason) => return Err(LoadError::Open { path, reason }),
        };
        // SAFETY: the query is the same function in every generation that has it:
        // `uint32_t souther_abi_generation(void)`.
        let found = unsafe {
            library
                .get::<GenerationQuery>(GENERATION_QUERY.as_bytes())
                .ok()
                .map(|query| query())
        };
        if found != Some(ABI_GENERATION) {
            return Err(LoadError::Generation { path, found });
        }
        // SAFETY: the library is of the generation that states the query as `SurfaceQuery`, which
        // writes `SURFACE_LENGTH` bytes through the address it is handed.
        let query = match unsafe { library.get::<SurfaceQuery>(SURFACE_QUERY.as_bytes()) } {
            Ok(query) => *query,
            Err(reason) => {
                return Err(LoadError::Missing {
                    name: SURFACE_QUERY.to_owned(),
                    reason,
                });
            }
        };
        let mut said = [0u8; SURFACE_LENGTH];
        // SAFETY: as above, and `said` is room for what it writes.
        unsafe { query(said.as_mut_ptr()) };
        if &said != surface {
            return Err(LoadError::Surface {
                path,
                expected: *surface,
                found: said,
            });
        }
        // SAFETY: the library is of the generation that states it as `ReleaseFn`.
        let release = match unsafe { library.get::<ReleaseFn>(b"souther_release") } {
            Ok(release) => *release,
            Err(reason) => {
                return Err(LoadError::Missing {
                    name: "souther_release".to_owned(),
                    reason,
                });
            }
        };
        *HOLDING
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .get_or_insert_with(HashMap::new)
            .entry(release as usize)
            .or_insert(0) += 1;
        Ok(NativeLibrary {
            library,
            path,
            release,
        })
    }

    /// Where it was loaded from.
    pub fn path(&self) -> &Path {
        &self.path
    }

    /// The function `name`, as `F`.
    ///
    /// # Safety
    ///
    /// `F` is the function pointer type the function is, and it is called only while this library
    /// is loaded.
    ///
    /// # Errors
    ///
    /// [`LoadError::Missing`] where the library exports nothing of that name.
    pub unsafe fn function<F: Copy>(&self, name: &str) -> Result<F, LoadError> {
        // SAFETY: what the caller says.
        match unsafe { self.library.get::<F>(name.as_bytes()) } {
            Ok(symbol) => Ok(*symbol),
            Err(reason) => Err(LoadError::Missing {
                name: name.to_owned(),
                reason,
            }),
        }
    }

    /// The runtime this library was built with, numbering its statuses as `statuses` does.
    ///
    /// # Safety
    ///
    /// `statuses` is what the library's manifest numbers them, and the runtime is used only while
    /// this library is loaded.
    ///
    /// # Errors
    ///
    /// Where the library has no `souther_scope_open` or `souther_scope_close`, or `statuses` does
    /// not name one a host has to tell apart.
    pub unsafe fn runtime(
        &self,
        statuses: &'static [(&'static str, u32)],
    ) -> Result<Runtime, LoadError> {
        let statuses = Statuses::new(statuses).map_err(LoadError::Status)?;
        // SAFETY: both are the runtime's, as the ABI states them, and the caller keeps this
        // library loaded while the runtime is used.
        unsafe {
            let open: ScopeOpenFn = self.function("souther_scope_open")?;
            let close: ScopeCloseFn = self.function("souther_scope_close")?;
            Ok(Runtime::new(open, close, statuses))
        }
    }
}

impl Drop for NativeLibrary {
    /// Drops what the library keeps beyond any scope where this is the last that holds it
    /// ([`HOLDING`]), and then lets the library go, which unloads it where this was the last.
    /// Nothing that calls into the library outlives the last that holds it, which is what
    /// `souther_release` asks: no call in flight.
    fn drop(&mut self) {
        let mut holding = HOLDING.lock().unwrap_or_else(PoisonError::into_inner);
        let counts = holding
            .as_mut()
            .expect("a library is counted where it is loaded");
        let held = counts
            .get_mut(&(self.release as usize))
            .expect("a library is counted where it is loaded");
        *held -= 1;
        if *held == 0 {
            counts.remove(&(self.release as usize));
            // SAFETY: the library is loaded until this returns, and nothing borrowed from it is
            // left in any that held it.
            unsafe { (self.release)() };
        }
    }
}

/// Why a library could not be loaded as its binding says it is.
///
/// What the loader said is kept as it said it, and is this error's source as well as part of what
/// it says, so a reporter that walks the chain and one that prints the error each have all of it.
#[derive(Debug)]
pub enum LoadError {
    /// The loader has no library at the path.
    Open {
        path: PathBuf,
        reason: libloading::Error,
    },
    /// The library exports no function of the name the binding calls.
    Missing {
        name: String,
        reason: libloading::Error,
    },
    /// The library answers to another ABI generation than [`ABI_GENERATION`], or has no query for
    /// one, which a library of generation 8 or earlier does not.
    Generation { path: PathBuf, found: Option<u32> },
    /// The library is of [`ABI_GENERATION`] and was linked beside another manifest and declarations
    /// than the binding was generated from: `expected` is the binding's surface and `found` the
    /// library's. The same names can be other cases in another order, or other fields, which the
    /// binding would read by the wrong tokens and layout.
    Surface {
        path: PathBuf,
        expected: [u8; SURFACE_LENGTH],
        found: [u8; SURFACE_LENGTH],
    },
    /// The binding names no status a host has to tell apart, or no `REQUIRED_FORM_HAS_NO_PLACE`,
    /// which this crate answers where text it hands over has no place as a `String`.
    Status(UnnamedStatus),
    /// The binding names no outcome a reading comes to.
    Outcome(&'static str),
}

impl fmt::Display for LoadError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            LoadError::Open { path, reason } => {
                write!(
                    f,
                    "no library could be loaded from {}: {reason}",
                    path.display()
                )
            }
            LoadError::Missing { name, reason } => write!(
                f,
                "the library has no function {name}, which its binding calls: {reason}"
            ),
            LoadError::Generation { path, found } => match found {
                Some(found) => write!(
                    f,
                    "{} answers to ABI generation {found}, and this runtime calls a library of \
                     generation {ABI_GENERATION}",
                    path.display()
                ),
                None => write!(
                    f,
                    "{} says no ABI generation, so it is of generation 8 or earlier, and this \
                     runtime calls a library of generation {ABI_GENERATION}",
                    path.display()
                ),
            },
            LoadError::Surface {
                path,
                expected,
                found,
            } => write!(
                f,
                "{} was linked beside another manifest than this binding was generated from (the \
                 binding's surface is {}, the library's {}): generate the binding from the \
                 library it loads",
                path.display(),
                hex(expected),
                hex(found)
            ),
            LoadError::Status(unnamed) => write!(f, "{unnamed}"),
            LoadError::Outcome(name) => write!(f, "the binding numbers no outcome {name}"),
        }
    }
}

impl std::error::Error for LoadError {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        match self {
            LoadError::Open { reason, .. } | LoadError::Missing { reason, .. } => Some(reason),
            LoadError::Status(_)
            | LoadError::Generation { .. }
            | LoadError::Surface { .. }
            | LoadError::Outcome(_) => None,
        }
    }
}

/// A surface as 64 lowercase hexadecimal digits, as a binding's generator wrote it.
fn hex(surface: &[u8; SURFACE_LENGTH]) -> String {
    surface.iter().map(|byte| format!("{byte:02x}")).collect()
}

type Of<A, R> = unsafe extern "C" fn(A) -> R;
type Of2<A, B, R> = unsafe extern "C" fn(A, B) -> R;
type Of3<A, B, C, R> = unsafe extern "C" fn(A, B, C) -> R;
type Of4<A, B, C, D, R> = unsafe extern "C" fn(A, B, C, D) -> R;
/// What a temporal with `N` numbers is read through: the value, then room for each number.
type Parts3 = unsafe extern "C" fn(Word, *mut i64, *mut i64, *mut i64);
type Parts6 =
    unsafe extern "C" fn(Word, *mut i64, *mut i64, *mut i64, *mut i64, *mut i64, *mut i64);
type Parts2 = unsafe extern "C" fn(Word, *mut i64, *mut i64);

/// Declares the runtime's functions this crate calls once, each by its field, its symbol and its
/// type, and makes of that one list the fields, the loading, and what the tests hold each type to:
/// the symbol a type is looked up under cannot be another than the one it is checked as.
macro_rules! runtime_functions {
    ($($field:ident: $symbol:literal => $type:ty,)*) => {
        /// The runtime's functions a binding reads and makes the words of a value through that are
        /// not the model's own: text, a `Decimal`, a temporal, and what a reading came to.
        struct Functions {
            $($field: $type,)*
        }

        impl Functions {
            /// Each of them in `library`.
            ///
            /// # Safety
            ///
            /// As [`Words::load`].
            unsafe fn load(library: &NativeLibrary) -> Result<Self, LoadError> {
                // SAFETY: each is the runtime's function of that name, of this type in the ABI
                // generation this crate calls ([`ABI_GENERATION`]), which `NativeLibrary::load`
                // held the library to; and the caller keeps the library loaded.
                unsafe {
                    Ok(Functions {
                        $($field: library.function($symbol)?,)*
                    })
                }
            }

            /// Each function's symbol and what its type is on the machine, for the tests that hold
            /// it to the generation's record.
            #[cfg(test)]
            fn table() -> Vec<(&'static str, crate::native::machine::Shape)> {
                vec![$(($symbol, crate::native::machine::of::<$type>()),)*]
            }
        }
    };
}

runtime_functions! {
    string_of_utf8: "souther_string_of_utf8" => Of3<*const u8, i64, *mut Word, u8>,
    string_length: "souther_string_length" => Of<Word, i64>,
    string_bytes: "souther_string_bytes" => Of<Word, *const u8>,
    decimal_of_parts: "souther_decimal_of_parts" => Of4<*const u8, i64, i64, *mut Word, u8>,
    decimal_unscaled: "souther_decimal_unscaled" => Of<Word, Word>,
    decimal_scale: "souther_decimal_scale" => Of<Word, i64>,
    date_of_parts: "souther_date_of_parts" => Of4<i64, i64, i64, *mut Word, u8>,
    date_parts: "souther_date_parts" => Parts3,
    time_of_parts: "souther_time_of_parts" => Of4<i64, i64, i64, *mut Word, u8>,
    time_parts: "souther_time_parts" => Parts3,
    datetime_of_parts: "souther_datetime_of_parts" => unsafe extern "C" fn(i64, i64, i64, i64, i64, i64, *mut Word) -> u8,
    datetime_parts: "souther_datetime_parts" => Parts6,
    instant_of_parts: "souther_instant_of_parts" => Of3<i64, i64, *mut Word, u8>,
    instant_parts: "souther_instant_parts" => Parts2,
    decoded_outcome: "souther_decoded_outcome" => Of<Word, i32>,
    decoded_value: "souther_decoded_value" => Of<Word, Word>,
    decoded_malformed_at: "souther_decoded_malformed_at" => Of<Word, i64>,
    decoded_issue_count: "souther_decoded_issue_count" => Of<Word, i64>,
    decoded_issue: "souther_decoded_issue" => Of2<Word, i64, Word>,
    issue_code: "souther_issue_code" => Of<Word, Word>,
    issue_message_key: "souther_issue_message_key" => Of<Word, Word>,
    issue_steps: "souther_issue_steps" => Of<Word, i64>,
    issue_step_key: "souther_issue_step_key" => Of2<Word, i64, Word>,
    issue_step_index: "souther_issue_step_index" => Of2<Word, i64, i64>,
    issue_meta: "souther_issue_meta" => Of<Word, Word>,
}

/// The runtime's functions this crate does not call, each with why: a function the generation
/// records that is neither called nor named here is one this crate was not written for.
#[cfg(test)]
const NOT_CALLED: &[(&str, &str)] = &[(
    "souther_issue_path",
    "the place of an issue as a JSON Pointer, which a C host prints; this crate reads the place \
     step by step, a key apart from an index",
)];

/// The runtime's functions a binding reads and makes the words of a value through, and what a
/// reading's outcomes are numbered.
pub struct Words {
    f: Functions,
    outcomes: Outcomes,
}

/// What a reading's outcomes are numbered, as the manifest numbers each of the four.
#[derive(Debug, Clone, Copy)]
struct Outcomes {
    value: i32,
    issues: i32,
    malformed: i32,
    unreadable: i32,
}

/// What a reading came to.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Outcome {
    Value,
    Issues,
    Malformed,
    /// No host value in the bytes, which this crate wrote from what raoh observed.
    Unreadable,
}

impl Outcomes {
    /// What `outcome` is, read as each of the four numbers it may be and nothing by elimination.
    ///
    /// # Panics
    ///
    /// Where it is none of them: the library answering what its manifest does not say a reading
    /// comes to, which no reading of the text was.
    fn of(&self, outcome: i32) -> Outcome {
        match outcome {
            it if it == self.value => Outcome::Value,
            it if it == self.issues => Outcome::Issues,
            it if it == self.malformed => Outcome::Malformed,
            it if it == self.unreadable => Outcome::Unreadable,
            it => panic!("the library answered a reading outcome {it} its manifest does not name"),
        }
    }
}

impl Words {
    /// The runtime's functions in `library`, and a reading's outcomes numbered as `outcomes` does.
    ///
    /// # Safety
    ///
    /// `outcomes` is what the library's manifest numbers them, and the functions are called only
    /// while `library` is loaded.
    ///
    /// # Errors
    ///
    /// Where the library has none of one of them, or `outcomes` does not name one.
    pub unsafe fn load(
        library: &NativeLibrary,
        outcomes: &'static [(&'static str, i32)],
    ) -> Result<Self, LoadError> {
        let outcome = |name: &'static str| {
            outcomes
                .iter()
                .find(|(it, _)| *it == name)
                .map(|(_, number)| *number)
                .ok_or(LoadError::Outcome(name))
        };
        Ok(Words {
            // SAFETY: what the caller says.
            f: unsafe { Functions::load(library) }?,
            outcomes: Outcomes {
                value: outcome("VALUE")?,
                issues: outcome("ISSUES")?,
                malformed: outcome("MALFORMED")?,
                unreadable: outcome("UNREADABLE")?,
            },
        })
    }

    /// `text` as the library holds text, made in `run`: for a call about to be made in it.
    ///
    /// The library puts text in NFC where it takes it, by the Unicode version the language names,
    /// and a Rust string is always UTF-8, which is all it asks.
    ///
    /// # Errors
    ///
    /// [`Failure::Abort`] of `REQUIRED_FORM_HAS_NO_PLACE` where `text`'s canonical value is longer
    /// than a `String` holds (spec §what-a-string-holds).
    pub fn string<L: Loaded>(&self, run: &mut Run<'_, L>, text: &str) -> Result<Word, Failure> {
        let length = i64::try_from(text.len()).expect("a string's length is a 64-bit count");
        let mut word = std::ptr::null();
        // SAFETY: the bytes are `length` bytes that may be read, and UTF-8; `word` is room for a
        // `Word`; the function is the library's, loaded while `self` is.
        let admitted = unsafe { (self.f.string_of_utf8)(text.as_ptr(), length, &mut word) };
        if admitted != 0 {
            Ok(word)
        } else {
            Err(run.library().runtime().statuses().no_place())
        }
    }

    /// The text of a string the library answered.
    ///
    /// # Safety
    ///
    /// `at` is a string the library answered, in a run that is still open.
    pub unsafe fn text(&self, at: Word) -> String {
        // SAFETY: what the caller says, and the library answers a length and the bytes of it.
        unsafe {
            let length = usize::try_from((self.f.string_length)(at))
                .expect("a string's length is never below nought");
            if length == 0 {
                return String::new();
            }
            let bytes = std::slice::from_raw_parts((self.f.string_bytes)(at), length);
            String::from_utf8(bytes.to_vec()).expect("the library's text is UTF-8")
        }
    }

    /// `decimal` as the library holds one, made in `run`.
    ///
    /// The unscaled digits are handed over as bytes, not a `String`: they are the integer's text
    /// and never the value's written form, so they are not measured against what a `String` holds
    /// (souther-native-compiler#109).
    ///
    /// # Errors
    ///
    /// [`Failure::ProtocolViolation`] where the library says the parts name no `Decimal`, which a
    /// [`Decimal`] never is: it holds itself to what the library takes where it is made.
    pub fn decimal<L: Loaded>(
        &self,
        _run: &mut Run<'_, L>,
        decimal: &Decimal,
    ) -> Result<Word, Failure> {
        let unscaled = decimal.unscaled();
        let length = i64::try_from(unscaled.len()).expect("an integer's length is a 64-bit count");
        let mut word = std::ptr::null();
        // SAFETY: the bytes are `length` bytes that may be read, `word` is room for a `Word`, and
        // the function is the library's, loaded while `self` is.
        let answered = unsafe {
            (self.f.decimal_of_parts)(
                unscaled.as_ptr(),
                length,
                i64::from(decimal.scale()),
                &mut word,
            )
        };
        made(answered, word)
    }

    /// A `Decimal` the library answered.
    ///
    /// # Safety
    ///
    /// `at` is a `Decimal` the library answered, in a run that is still open.
    pub unsafe fn amount(&self, at: Word) -> Decimal {
        // SAFETY: what the caller says.
        unsafe {
            let unscaled = self.text((self.f.decimal_unscaled)(at));
            let scale = i32::try_from((self.f.decimal_scale)(at))
                .expect("a Decimal's scale is a 32-bit number");
            Decimal::new(&unscaled, scale).expect("the library's Decimal is one")
        }
    }

    /// `date` as the library holds one, made in `run` of its year, month and day.
    ///
    /// # Errors
    ///
    /// [`Failure::ProtocolViolation`] where the library says they name no `Date`, which a [`Date`]
    /// never is: it is held to the days a `Date` holds where it is made.
    pub fn date<L: Loaded>(&self, _run: &mut Run<'_, L>, date: Date) -> Result<Word, Failure> {
        let mut word = std::ptr::null();
        // SAFETY: `word` is room for a `Word`, and the function is the library's.
        let answered = unsafe {
            (self.f.date_of_parts)(
                i64::from(date.year()),
                i64::from(date.month()),
                i64::from(date.day()),
                &mut word,
            )
        };
        made(answered, word)
    }

    /// A `Date` the library answered.
    ///
    /// # Safety
    ///
    /// `at` is a `Date` the library answered, in a run that is still open.
    pub unsafe fn date_of(&self, at: Word) -> Date {
        let [year, month, day] = unsafe { self.three(self.f.date_parts, at) };
        Date::new(narrowed(year), narrowed(month), narrowed(day))
            .expect("the library's Date is a day a Date holds")
    }

    /// `time` as the library holds one, made in `run`.
    ///
    /// # Errors
    ///
    /// As [`Words::date`].
    pub fn time<L: Loaded>(&self, _run: &mut Run<'_, L>, time: Time) -> Result<Word, Failure> {
        let mut word = std::ptr::null();
        // SAFETY: as in `date`.
        let answered = unsafe {
            (self.f.time_of_parts)(
                i64::from(time.hour()),
                i64::from(time.minute()),
                i64::from(time.second()),
                &mut word,
            )
        };
        made(answered, word)
    }

    /// A `Time` the library answered.
    ///
    /// # Safety
    ///
    /// As [`Words::date_of`].
    pub unsafe fn time_of(&self, at: Word) -> Time {
        let [hour, minute, second] = unsafe { self.three(self.f.time_parts, at) };
        Time::new(narrowed(hour), narrowed(minute), narrowed(second))
            .expect("the library's Time is a time of day")
    }

    /// `date_time` as the library holds one, made in `run`.
    ///
    /// # Errors
    ///
    /// As [`Words::date`].
    pub fn date_time<L: Loaded>(
        &self,
        _run: &mut Run<'_, L>,
        date_time: DateTime,
    ) -> Result<Word, Failure> {
        let (date, time) = (date_time.date(), date_time.time());
        let mut word = std::ptr::null();
        // SAFETY: as in `date`.
        let answered = unsafe {
            (self.f.datetime_of_parts)(
                i64::from(date.year()),
                i64::from(date.month()),
                i64::from(date.day()),
                i64::from(time.hour()),
                i64::from(time.minute()),
                i64::from(time.second()),
                &mut word,
            )
        };
        made(answered, word)
    }

    /// A `DateTime` the library answered.
    ///
    /// # Safety
    ///
    /// As [`Words::date_of`].
    pub unsafe fn date_time_of(&self, at: Word) -> DateTime {
        let mut parts = [0_i64; 6];
        let [year, month, day, hour, minute, second] = &mut parts;
        // SAFETY: what the caller says, and each is room for an `Int`.
        unsafe { (self.f.datetime_parts)(at, year, month, day, hour, minute, second) };
        let [year, month, day, hour, minute, second] = parts;
        DateTime::new(
            Date::new(narrowed(year), narrowed(month), narrowed(day))
                .expect("the library's DateTime is on a day a Date holds"),
            Time::new(narrowed(hour), narrowed(minute), narrowed(second))
                .expect("the library's DateTime is at a time of day"),
        )
    }

    /// `instant` as the library holds one, made in `run`.
    ///
    /// # Errors
    ///
    /// As [`Words::date`].
    pub fn instant<L: Loaded>(
        &self,
        _run: &mut Run<'_, L>,
        instant: Instant,
    ) -> Result<Word, Failure> {
        let mut word = std::ptr::null();
        // SAFETY: as in `date`.
        let answered = unsafe {
            (self.f.instant_of_parts)(instant.second(), i64::from(instant.nano()), &mut word)
        };
        made(answered, word)
    }

    /// An `Instant` the library answered.
    ///
    /// # Safety
    ///
    /// As [`Words::date_of`].
    pub unsafe fn instant_of(&self, at: Word) -> Instant {
        let (mut second, mut nano) = (0, 0);
        // SAFETY: what the caller says, and each is room for an `Int`.
        unsafe { (self.f.instant_parts)(at, &mut second, &mut nano) };
        Instant::new(second, narrowed(nano)).expect("the library's Instant is a moment one holds")
    }

    /// The three numbers `parts` writes of `at`.
    ///
    /// # Safety
    ///
    /// As [`Words::date_of`], and `parts` is the library's function reading a value of `at`'s type.
    unsafe fn three(&self, parts: Parts3, at: Word) -> [i64; 3] {
        let [mut a, mut b, mut c] = [0; 3];
        // SAFETY: what the caller says, and each is room for an `Int`.
        unsafe { parts(at, &mut a, &mut b, &mut c) };
        [a, b, c]
    }

    /// What a reading came to: the value `made` makes of what was read, the issues found in it,
    /// or an `invalid_format` issue where the text is not JSON.
    ///
    /// # Safety
    ///
    /// `decoded` is what a reading the library answered wrote, in a run that is still open.
    pub unsafe fn reading<T>(
        &self,
        decoded: Word,
        made: impl FnOnce(NonNull<u8>) -> T,
    ) -> Reading<T> {
        // SAFETY: what the caller says; the library answers each of these of a reading.
        unsafe {
            let mut issues = raoh::Issues::new();
            match self.outcomes.of((self.f.decoded_outcome)(decoded)) {
                Outcome::Value => {
                    let value = NonNull::new((self.f.decoded_value)(decoded).cast_mut())
                        .expect("a reading that read a value answers it");
                    return Reading::Value(made(value));
                }
                Outcome::Issues => {
                    for at in 0..(self.f.decoded_issue_count)(decoded) {
                        issues.push(self.issue((self.f.decoded_issue)(decoded, at)));
                    }
                }
                Outcome::Malformed => {
                    let at = (self.f.decoded_malformed_at)(decoded);
                    issues.push(
                        raoh::Issue::new(raoh::codes::INVALID_FORMAT)
                            .with_message(format!("the text stops being JSON at byte {at}")),
                    );
                }
                Outcome::Unreadable => {
                    panic!("the library read no host value in what this crate wrote")
                }
            }
            Reading::Issues(issues)
        }
    }

    /// One issue a reading found, as Raoh holds one. The code, the message key and the metadata
    /// are Raoh's already, so this changes how they are held and not what they say; the library
    /// gives no message, and a resolver words one by the key.
    ///
    /// # Safety
    ///
    /// As [`Words::reading`].
    unsafe fn issue(&self, issue: Word) -> raoh::Issue {
        // SAFETY: what the caller says.
        unsafe {
            let code = self.text((self.f.issue_code)(issue));
            let key = self.text((self.f.issue_message_key)(issue));
            let path = self.place(issue);
            let meta = self.text((self.f.issue_meta)(issue));
            let serde_json::Value::Object(meta) =
                serde_json::from_str(&meta).expect("the library writes metadata as JSON")
            else {
                panic!("the library writes metadata as a JSON object, and wrote {meta}");
            };
            let mut made = raoh::Issue::new(code).with_message_key(key).at(path);
            for (name, said) in meta {
                made = made.with_meta(name, meta_value(said));
            }
            made
        }
    }

    /// Where `issue` was found, as raoh holds a place: its segments, each a key as it is and an
    /// index as its decimal, which is how raoh writes an index.
    ///
    /// # Safety
    ///
    /// As [`Words::reading`].
    unsafe fn place(&self, issue: Word) -> raoh::Pointer {
        // SAFETY: what the caller says; the library answers each step below the count as a key or
        // an index.
        unsafe {
            (0..(self.f.issue_steps)(issue))
                .map(|at| {
                    let key = (self.f.issue_step_key)(issue, at);
                    if key.is_null() {
                        let index = (self.f.issue_step_index)(issue, at);
                        assert!(
                            index >= 0,
                            "the library answers each step of an issue's place as a key or an index"
                        );
                        index.to_string()
                    } else {
                        self.text(key)
                    }
                })
                .collect()
        }
    }
}

/// A value of an issue's metadata as the library writes it, an object of one member named for its
/// type in Raoh's value model, made a value of that type: a `Decimal` at the scale it was written
/// at, so `5` and `1.50` are the decimals they are, and a date, a time, a date-time or an instant
/// as Raoh reads one, so a date is not text, as the JVM's issue holds them.
///
/// The library writes nothing else, so anything else is a library of another contract, which the
/// generation it was loaded at already refused.
fn meta_value(said: serde_json::Value) -> raoh::MetaValue {
    let serde_json::Value::Object(typed) = said else {
        panic!("the library writes a value of metadata as its type, and wrote {said}");
    };
    let mut members = typed.into_iter();
    let (Some((name, value)), None) = (members.next(), members.next()) else {
        panic!("the library writes a value of metadata as one member, its type");
    };
    match (name.as_str(), value) {
        ("int", serde_json::Value::Number(n)) => {
            raoh::MetaValue::Int(n.as_i64().expect("the library writes an int of 64 bits"))
        }
        ("decimal", serde_json::Value::String(text)) => raoh::MetaValue::Decimal(
            text.parse()
                .expect("the library writes a decimal as its text"),
        ),
        ("string", serde_json::Value::String(text)) => raoh::MetaValue::String(text),
        ("bool", serde_json::Value::Bool(truth)) => raoh::MetaValue::Bool(truth),
        ("date", serde_json::Value::String(text)) => raoh::MetaValue::Date(
            text.parse()
                .expect("the library writes a date as Raoh reads one"),
        ),
        ("time", serde_json::Value::String(text)) => raoh::MetaValue::Time(
            text.parse()
                .expect("the library writes a time as Raoh reads one"),
        ),
        ("datetime", serde_json::Value::String(text)) => raoh::MetaValue::DateTime(
            text.parse()
                .expect("the library writes a date-time as Raoh reads one"),
        ),
        ("instant", serde_json::Value::String(text)) => raoh::MetaValue::Instant(
            text.parse()
                .expect("the library writes an instant as Raoh reads one"),
        ),
        ("list", serde_json::Value::Array(items)) => {
            raoh::MetaValue::List(items.into_iter().map(meta_value).collect())
        }
        (name, value) => panic!("the library writes no {name} of {value}"),
    }
}

/// What reading a value out of its external form came to: the value, or the issues found in it.
#[derive(Debug)]
pub enum Reading<T> {
    Value(T),
    Issues(raoh::Issues),
}

impl<T> Reading<T> {
    /// The value, or the issues, as a `Result`.
    pub fn into_result(self) -> Result<T, raoh::Issues> {
        match self {
            Reading::Value(value) => Ok(value),
            Reading::Issues(issues) => Err(issues),
        }
    }
}

/// What constructing a value came to: the value, or the issue where what was handed over does not
/// hold what the type states, the one the type's decoder answers for the same value: the
/// constraint the clause is, or the type and the clause.
#[derive(Debug)]
pub enum Construction<T> {
    Value(T),
    Rejected(raoh::Issue),
}

impl<T> Construction<T> {
    /// What the reading a constructor answered came to: the value, or the issue of the one clause
    /// that did not hold, which stops a construction where it stands.
    ///
    /// # Panics
    ///
    /// Where the reading holds other than one issue, which no construction answers.
    pub fn of(reading: Reading<T>) -> Self {
        match reading {
            Reading::Value(value) => Construction::Value(value),
            Reading::Issues(issues) => {
                let mut issues = issues.into_iter();
                let (Some(issue), None) = (issues.next(), issues.next()) else {
                    panic!("a construction is refused by the one clause that did not hold")
                };
                Construction::Rejected(issue)
            }
        }
    }

    /// The value, or the issue, as a `Result`.
    pub fn into_result(self) -> Result<T, raoh::Issue> {
        match self {
            Construction::Value(value) => Ok(value),
            Construction::Rejected(issue) => Err(issue),
        }
    }
}

/// The value a function making one wrote, where it answered that it made one: for this crate and
/// for generated code, which makes a list the same way.
///
/// A value this crate hands over is one of its own types, each held where it is made to what the
/// library takes, and a list is one of a Rust slice's length, so a refusal is the library and this
/// binding disagreeing about what a value is.
///
/// # Errors
///
/// [`Failure::ProtocolViolation`] where it answered that it made none.
pub fn made(made: u8, word: Word) -> Result<Word, Failure> {
    if made != 0 {
        Ok(word)
    } else {
        Err(Failure::ProtocolViolation)
    }
}

/// A number the library answered for a part of a value, as the narrower type this crate holds it
/// in: the library answers only numbers a value of the type has.
fn narrowed<T: TryFrom<i64>>(number: i64) -> T {
    T::try_from(number)
        .unwrap_or_else(|_| panic!("the library answered {number}, which no part of the value is"))
}

/// What a type this crate writes of the ABI is on the machine, for the tests that hold it to what
/// the generation records: each word as its representation, handed over or room for one.
#[cfg(test)]
pub(crate) mod machine {
    use souther_native_abi::{HostParameter, Representation, RuntimeFunction};

    /// One parameter: a word handed over, or room the function writes one through.
    #[derive(Debug, Clone, Copy, PartialEq, Eq)]
    pub(crate) enum Taken {
        Given(Representation),
        Room(Representation),
    }

    /// What a function takes and answers.
    pub(crate) type Shape = (Vec<Taken>, Option<Representation>);

    /// A word as the machine holds it.
    pub(crate) trait Held {
        const IS: Representation;
    }

    macro_rules! held {
        ($($ty:ty => $is:ident),* $(,)?) => { $(impl Held for $ty { const IS: Representation = Representation::$is; })* };
    }

    held! { u8 => U8, u32 => U32, i32 => I32, i64 => I64, *const u8 => Address, crate::run::RawScope => I64 }

    /// A parameter as the machine takes it.
    pub(crate) trait Parameter {
        const TAKEN: Taken;
    }

    macro_rules! given {
        ($($ty:ty),*) => { $(impl Parameter for $ty { const TAKEN: Taken = Taken::Given(<$ty as Held>::IS); })* };
    }

    macro_rules! room {
        ($($ty:ty),*) => { $(impl Parameter for *mut $ty { const TAKEN: Taken = Taken::Room(<$ty as Held>::IS); })* };
    }

    given!(u8, u32, i32, i64, *const u8, crate::run::RawScope);
    room!(u8, i64, *const u8);

    /// A function pointer as what it takes and answers.
    pub(crate) trait Function {
        fn shape() -> Shape;
    }

    macro_rules! function {
        ($($taken:ident),*) => {
            impl<$($taken: Parameter,)* R: Held> Function for unsafe extern "C" fn($($taken),*) -> R {
                fn shape() -> Shape {
                    (vec![$($taken::TAKEN),*], Some(R::IS))
                }
            }
            impl<$($taken: Parameter),*> Function for unsafe extern "C" fn($($taken),*) {
                fn shape() -> Shape {
                    (vec![$($taken::TAKEN),*], None)
                }
            }
        };
    }

    function!();
    function!(A);
    function!(A, B);
    function!(A, B, C);
    function!(A, B, C, D);
    function!(A, B, C, D, E);
    function!(A, B, C, D, E, F);
    function!(A, B, C, D, E, F, G);

    pub(crate) fn of<F: Function>() -> Shape {
        F::shape()
    }

    /// What the generation records a function as, on the machine.
    pub(crate) fn recorded(function: &RuntimeFunction) -> Shape {
        (
            function
                .takes
                .iter()
                .map(|it| match it {
                    HostParameter::Given(word) => Taken::Given(word.representation()),
                    HostParameter::Room(word) => Taken::Room(word.representation()),
                    HostParameter::Slice(word) => {
                        panic!("the runtime takes no slice of {}", word.spelt())
                    }
                })
                .collect(),
            function.answers.map(|it| it.representation()),
        )
    }
}

#[cfg(test)]
mod tests {
    /// Each of the four a reading comes to is read as itself, and a number that is none of them is
    /// the library breaking its manifest, which is not read as text that was not JSON.
    #[test]
    fn a_reading_outcome_is_one_of_the_four_or_a_broken_manifest() {
        let outcomes = super::Outcomes {
            value: 0,
            issues: 1,
            malformed: 2,
            unreadable: 3,
        };
        assert_eq!(outcomes.of(0), super::Outcome::Value);
        assert_eq!(outcomes.of(1), super::Outcome::Issues);
        assert_eq!(outcomes.of(2), super::Outcome::Malformed);
        assert_eq!(outcomes.of(3), super::Outcome::Unreadable);
        assert!(std::panic::catch_unwind(|| outcomes.of(4)).is_err());
    }

    use super::ReleaseFn;
    use super::machine::{Shape, Taken, of, recorded};
    use super::{ABI_GENERATION, Functions, GENERATION_QUERY, GenerationQuery, NOT_CALLED};
    use crate::run::{ScopeCloseFn, ScopeOpenFn};
    use souther_native_abi::{HOST_RUNTIME, Representation};
    use std::collections::BTreeMap;

    /// Every function of the runtime's this crate calls is the type the generation it calls a
    /// library as records, looked up under the symbol it records, and it calls every one: a type
    /// written here that the ABI moved from is a call made as something it is not, which nothing
    /// else would find before a host did.
    #[test]
    fn every_runtime_function_is_the_type_its_generation_records() {
        let mut written: BTreeMap<&str, Shape> = Functions::table().into_iter().collect();
        written.insert("souther_scope_open", of::<ScopeOpenFn>());
        written.insert("souther_scope_close", of::<ScopeCloseFn>());
        written.insert("souther_release", of::<ReleaseFn>());
        let mut recorded: BTreeMap<&str, Shape> = HOST_RUNTIME
            .iter()
            .map(|it| (it.name, recorded(it)))
            .collect();
        for (name, _) in NOT_CALLED {
            assert!(
                recorded.remove(name).is_some(),
                "{name} is named as not called, and the generation records no such function"
            );
        }
        assert_eq!(written, recorded);
    }

    /// The generation query is the one the ABI states, and so is the generation this calls.
    #[test]
    fn the_generation_asked_is_the_one_the_abi_states() {
        assert_eq!(GENERATION_QUERY, souther_native_abi::GENERATION_QUERY);
        assert_eq!(
            of::<GenerationQuery>(),
            (Vec::<Taken>::new(), Some(Representation::U32))
        );
        assert_eq!(ABI_GENERATION, souther_native_abi::ABI_GENERATION);
    }
}
