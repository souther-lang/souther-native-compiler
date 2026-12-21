//! `native_status`'s table, held to a fixture a Java test reads too.
//!
//! `AbortKind -> Status` is written once, in `native_status`, and read a second time by
//! `Running`'s Java test harness — which has to turn a run's own status back into the `AbortKind`
//! it came from to assert anything about which one it was, and cannot reach a private Rust
//! function to ask. That second reading is a hand-written copy of this table, and a member spelt
//! a different number on either side would read without complaint and mean something other than
//! what either side thinks it does — the same failure mode `vocabularies.rs` closes for `Op` and
//! `Prim`, closed here the same way: this side writes the fixture out from what `native_status`
//! actually answers today, and the other side's test reads it back and is held to it.

use souther_native_driver::native_status;
use souther_native_driver::transport::AbortKind;

/// The numbers of this generation, which this test and the Java harness both read: the record is
/// named for the generation, and is read by the number the `abi` crate says the generation is.
///
/// A number is one generation's. An object built before a number moved hands the old one to an
/// object built after, which reads it as the new one, and the two link, so a reason answering
/// another number than the record has needs the next generation, which records the numbers it
/// starts from under its own name. A generation that moved and recorded none has no record here,
/// and is asked for one. A reason the record does not have yet is an addition, which no object
/// built before it answers, and is recorded under the generation as it stands.
fn recorded() -> serde_json::Map<String, serde_json::Value> {
    let generation = souther_native_abi::ABI_GENERATION;
    let record = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("tests")
        .join(format!("abort-status-abi{generation}.json"));
    let text = std::fs::read_to_string(&record).unwrap_or_else(|_| {
        panic!(
            "no record of the numbers of generation {generation} at {}: a generation that moves \
             records the numbers it starts from",
            record.display()
        )
    });
    serde_json::from_str(&text).unwrap()
}

#[test]
fn every_reason_answers_the_number_its_generation_recorded() {
    let recorded = recorded();
    let generation = souther_native_abi::ABI_GENERATION;
    let now: Vec<(&str, u64)> = AbortKind::ALL
        .iter()
        .map(|kind| (kind.spelt(), u64::from(native_status(*kind))))
        .collect();

    let moved: Vec<String> = recorded
        .iter()
        .filter(|(name, number)| !now.contains(&(name.as_str(), number.as_u64().unwrap())))
        .map(|(name, number)| format!("{name} = {number}"))
        .collect();
    assert!(
        moved.is_empty(),
        "generation {generation} recorded numbers no reason answers any more, and an object \
         built before the change still hands them on. Add a generation to `GENERATIONS` in the \
         abi crate and record its numbers under it. What moved: {moved:?}"
    );
    let added: Vec<String> = now
        .iter()
        .filter(|(name, _)| !recorded.contains_key(*name))
        .map(|(name, number)| format!("{name} = {number}"))
        .collect();
    assert!(
        added.is_empty(),
        "a reason answers a number generation {generation} has not recorded; it is compatible, \
         and is recorded under generation {generation}. What was added: {added:?}"
    );
}

/// Every reason a computation ends is its own number, and none is `ANSWERED` or one the `abi` crate
/// reserves for what a host brings about: a caller tells them apart by the number alone, and the
/// Java harness, the header and the manifest all read it back that way. The fixture above would
/// carry two names for one number without complaint. The driver holds the same at compile time;
/// this says it where the fixture is.
#[test]
fn every_abort_answers_a_number_of_its_own() {
    let mut seen = vec![souther_native_abi::ANSWERED];
    seen.extend(
        souther_native_abi::HOST_STATUSES
            .iter()
            .chain(souther_native_abi::EXECUTION_STATUSES)
            .chain(souther_native_abi::ADMISSION_STATUSES)
            .chain(souther_native_abi::EXAMPLE_STATUSES)
            .map(|(_, number)| *number),
    );
    for kind in AbortKind::ALL {
        let number = native_status(kind);
        assert!(
            !seen.contains(&number),
            "{} answers {number}, which is already answered",
            kind.spelt()
        );
        seen.push(number);
    }
}
