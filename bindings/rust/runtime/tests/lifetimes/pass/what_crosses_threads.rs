// What a host may hand to another thread or share between threads: every public type that holds
// nothing of a run. A run and a value are neither (`fail/*_another_thread.rs`); a change that made
// one of these stop being so would break a host that relies on it as surely as a signature would.

use souther_binding_runtime::{
    Abort, AlreadyRunning, CallbackFailure, Date, DateTime, Decimal, Failure, HostFailure, Instant,
    LoadError, Made, NativeLibrary, NotADecimal, NotATemporal, NotRun, RawScope, Row, RowIdentity,
    RowKind, RowOutcome, Runtime, Statuses, Time, UnnamedStatus,
};

fn both<T: Send + Sync>() {}

fn main() {
    both::<Abort>();
    both::<AlreadyRunning>();
    both::<CallbackFailure>();
    both::<Date>();
    both::<DateTime>();
    both::<Decimal>();
    both::<Failure>();
    both::<HostFailure>();
    both::<Instant>();
    both::<LoadError>();
    both::<Made>();
    both::<NativeLibrary>();
    both::<NotADecimal>();
    both::<NotATemporal>();
    both::<NotRun>();
    both::<RawScope>();
    both::<Row>();
    both::<RowIdentity>();
    both::<RowKind>();
    both::<RowOutcome>();
    both::<Runtime>();
    both::<Statuses>();
    both::<Time>();
    both::<UnnamedStatus>();
}
