//! A row stands in for what its behavior requires with what it states, and its entry runs it with
//! nothing handed: the stand-ins are in the object, as functions answering the way upstream's
//! `StandsIn.answering` does, and the row's entry calls the behavior with a capability of each.
//!
//! The first entry stating the arguments a call arrived with answers; where none does, what the row
//! states for the rest; and where it states nothing for the rest, `FAKE_NO_OUTPUT`, which is not a
//! language abort and not a host's status (upstream files it as the row's fake resolution failing).
//! The checker refuses a program whose rows ask a stand-in for what it does not state, so the last
//! is reached here from a document written by hand.

use serde_json::{Value, json};
use souther_native_driver::transport::AbortKind;
use souther_native_driver::{native_status, object_for};
use std::fs;
use std::process::Command;
use tempfile::tempdir;

mod support;

/// `m.twice`, which requires `m.lookUp` and answers what it answers doubled.
const ENSURES: &str = include_str!("ensures.transport.json");

fn int(value: i64) -> Value {
    json!({"core": "int", "value": value, "type": {"prim": "INT"}, "aborts": []})
}

/// A row of `m.twice` handed `a`, standing in for `m.lookUp` with `(1) -> 21` and `otherwise`.
fn row(at: usize, a: i64, otherwise: Option<i64>) -> Value {
    json!({
        "behavior": "twice",
        "at": at,
        "identity": {"unnamed": at + 1},
        "body": {
            "core": "call",
            "reaches": {"is": "behavior", "declared": "m.twice"},
            "arguments": [int(a)],
            "type": {"prim": "INT"},
            "aborts": []
        },
        "standsIn": [{
            "module": "m",
            "name": "lookUp",
            "entries": [{"arguments": [int(1)], "answer": int(21)}],
            "otherwise": otherwise.map(int)
        }],
        "expects": {"is": "owed"}
    })
}

const HARNESS: &str = r#"
#include <inttypes.h>
#include <stdint.h>
#include <stdio.h>

extern uint32_t stated(int64_t *) __asm__("PREFIXsouther@.m.twice$example$0");
extern uint32_t rest(int64_t *) __asm__("PREFIXsouther@.m.twice$example$1");
extern uint32_t unstated(int64_t *) __asm__("PREFIXsouther@.m.twice$example$2");
extern int64_t souther_scope_open(void);
extern uint8_t souther_scope_close(int64_t);

static void ran(const char *what, uint32_t (*row)(int64_t *)) {
    int64_t scope = souther_scope_open();
    int64_t answer = -1;
    uint32_t status = row(&answer);
    printf("%s %u %" PRId64 "\n", what, status, answer);
    souther_scope_close(scope);
}

int main(void) {
    ran("stated", stated);
    ran("rest", rest);
    ran("unstated", unstated);
    return 0;
}
"#;

#[test]
fn a_row_stands_in_with_the_first_entry_stating_the_call_and_otherwise_with_the_rest() {
    let mut document: Value = serde_json::from_str(ENSURES).unwrap();
    document["modules"][0]["examples"] =
        json!([row(0, 1, None), row(1, 2, Some(5)), row(2, 2, None)]);

    let into = tempdir().unwrap();
    let object = into.path().join("m.o");
    fs::write(&object, object_for(&document.to_string()).unwrap()).unwrap();
    let harness = into.path().join("harness.c");
    fs::write(&harness, support::harness(HARNESS)).unwrap();
    let executable = into.path().join("standing");
    let linked = Command::new("cc")
        .arg("-o")
        .arg(&executable)
        .arg(&harness)
        .arg(&object)
        .args(support::runtime_arguments())
        .output()
        .unwrap();
    assert!(
        linked.status.success(),
        "{}",
        String::from_utf8_lossy(&linked.stderr)
    );
    let run = Command::new(&executable).output().unwrap();

    assert_eq!(
        String::from_utf8(run.stdout).unwrap(),
        format!(
            "stated 0 42\nrest 0 10\nunstated {} -1\n",
            souther_native_abi::FAKE_NO_OUTPUT
        )
    );
}

/// A row standing in for other than what its behavior requires, in that order, is the two halves
/// disagreeing: its entry would call the behavior with a capability of one dependency in the place
/// of another.
#[test]
fn a_row_standing_in_for_other_than_what_its_behavior_requires_is_refused() {
    let mut document: Value = serde_json::from_str(ENSURES).unwrap();
    let mut standing = row(0, 1, None);
    standing["standsIn"][0]["name"] = json!("find");
    document["modules"][0]["examples"] = json!([standing]);

    let refused = object_for(&document.to_string()).expect_err("a stand-in out of place");

    assert!(
        refused
            .to_string()
            .contains("in the order the behavior requires them"),
        "{refused}"
    );
}

const ANSWERED_BY_WHAT_IS_HANDED: &str = r#"
#include <inttypes.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>

typedef struct { void (*invoke)(void); const void *environment; } capability;

extern uint32_t looked(const capability *const *, int64_t *)
    __asm__("PREFIXsouther@.m.lookUp$example$0");

static uint32_t implemented(const void *environment, int64_t a, int64_t *out) {
    (void) environment;
    *out = a * 7;
    return 0;
}

static const capability implementation = {(void (*)(void)) implemented, NULL};
static const capability *const handed[] = {&implementation};

int main(void) {
    int64_t answer = -1;
    uint32_t status = looked(NULL, &answer);
    printf("%u %" PRId64 "\n", status, answer);
    answer = -1;
    status = looked(handed, &answer);
    printf("%u %" PRId64 "\n", status, answer);
    return 0;
}
"#;

/// A row of a behavior a host implements states what the host's implementation answers, and
/// nothing in the object answers it: the behavior has no symbol. So its entry is handed the
/// capability of what answers it, first, as a published behavior's symbol is handed what it was
/// constructed with, and runs against that; handed nothing for it, it answers `INJECTION_UNBOUND`,
/// as any call handed nothing does, rather than calling something no object defines.
#[test]
fn a_row_of_what_a_host_implements_runs_against_what_it_is_handed() {
    let mut document: Value = serde_json::from_str(ENSURES).unwrap();
    document["modules"][0]["examples"] = json!([{
        "behavior": "lookUp",
        "at": 0,
        "identity": {"unnamed": 1},
        "body": {
            "core": "call",
            "reaches": {"is": "behavior", "declared": "m.lookUp"},
            "arguments": [int(1)],
            "type": {"prim": "INT"},
            "aborts": []
        },
        "standsIn": [],
        "expects": {"is": "owed"}
    }]);

    let into = tempdir().unwrap();
    let object = into.path().join("m.o");
    fs::write(&object, object_for(&document.to_string()).unwrap()).unwrap();
    let harness = into.path().join("harness.c");
    fs::write(&harness, support::harness(ANSWERED_BY_WHAT_IS_HANDED)).unwrap();
    let executable = into.path().join("answered");
    let linked = Command::new("cc")
        .arg("-o")
        .arg(&executable)
        .arg(&harness)
        .arg(&object)
        .args(support::runtime_arguments())
        .output()
        .unwrap();
    assert!(
        linked.status.success(),
        "{}",
        String::from_utf8_lossy(&linked.stderr)
    );
    let run = Command::new(&executable).output().unwrap();

    assert_eq!(
        String::from_utf8(run.stdout).unwrap(),
        format!("{} -1\n0 7\n", souther_native_abi::INJECTION_UNBOUND)
    );
}

/// A row the compile could not read stands at a place among its behavior's rows as a row it read
/// does, and is of a behavior its module declares: one claiming the place of another, or naming a
/// behavior the module does not declare, is the two halves disagreeing.
#[test]
fn a_row_the_compile_could_not_read_is_held_to_its_place_and_its_behavior() {
    let unread = |behavior: &str, at: usize| {
        json!({
            "behavior": behavior,
            "at": at,
            "identity": {"unnamed": at + 1},
            "why": "a value it cannot build"
        })
    };
    for (unreproducible, refusal) in [
        (
            json!([unread("twice", 0)]),
            "has two rows both written at 0",
        ),
        (
            json!([unread("twice", 1), unread("twice", 1)]),
            "has two rows both written at 1",
        ),
        (
            json!([unread("thrice", 1)]),
            "a behavior it does not declare",
        ),
    ] {
        let mut document: Value = serde_json::from_str(ENSURES).unwrap();
        document["modules"][0]["examples"] = json!([row(0, 1, None)]);
        document["modules"][0]["unreproducible"] = unreproducible;

        let refused = object_for(&document.to_string()).expect_err(refusal);

        assert!(refused.to_string().contains(refusal), "{refused}");
    }
}

/// `lib.held.shrunk`, which requires `lib.held.shrink`: a behavior with a body, whose answer is
/// held to being no more than what it was handed.
const STANDING_IN: &str = include_str!("standing_in.transport.json");

/// `app.uses.used`, of another build, which requires the same `lib.held.shrink`.
const STANDING_IN_ELSEWHERE: &str = include_str!("standing_in_elsewhere.transport.json");

/// A row of `module`'s `behavior` handed five, standing in for `lib.held.shrink` with `answer`
/// whatever it is asked.
fn shrinking(module: &str, behavior: &str, at: usize, answer: i64) -> Value {
    json!({
        "behavior": behavior,
        "at": at,
        "identity": {"unnamed": at + 1},
        "body": {
            "core": "call",
            "reaches": {"is": "behavior", "declared": format!("{module}.{behavior}")},
            "arguments": [int(5)],
            "type": {"prim": "INT"},
            "aborts": []
        },
        "standsIn": [{
            "module": "lib.held",
            "name": "shrink",
            "entries": [],
            "otherwise": int(answer)
        }],
        "expects": {"is": "owed"}
    })
}

const TWO_ROWS: &str = r#"
#include <inttypes.h>
#include <stdint.h>
#include <stdio.h>

extern uint32_t kept(int64_t *) __asm__("PREFIXsouther@.BEHAVIOR$example$0");
extern uint32_t broken(int64_t *) __asm__("PREFIXsouther@.BEHAVIOR$example$1");
extern int64_t souther_scope_open(void);
extern uint8_t souther_scope_close(int64_t);

static void ran(const char *what, uint32_t (*row)(int64_t *)) {
    int64_t scope = souther_scope_open();
    int64_t answer = -1;
    uint32_t status = row(&answer);
    printf("%s %u %" PRId64 "\n", what, status, answer);
    souther_scope_close(scope);
}

int main(void) {
    ran("kept", kept);
    ran("broken", broken);
    return 0;
}
"#;

/// What the first two rows of `behavior` answer, run from `objects` linked together: the first
/// under `kept` and the second under `broken`.
fn two_rows_of(behavior: &str, objects: &[Vec<u8>]) -> String {
    let into = tempdir().unwrap();
    let harness = into.path().join("harness.c");
    fs::write(
        &harness,
        support::harness(&TWO_ROWS.replace("BEHAVIOR", behavior)),
    )
    .unwrap();
    let executable = into.path().join("standing");
    let mut linking = Command::new("cc");
    linking.arg("-o").arg(&executable).arg(&harness);
    for (at, object) in objects.iter().enumerate() {
        let written = into.path().join(format!("{at}.o"));
        fs::write(&written, object).unwrap();
        linking.arg(written);
    }
    let linked = linking.args(support::runtime_arguments()).output().unwrap();
    assert!(
        linked.status.success(),
        "{}",
        String::from_utf8_lossy(&linked.stderr)
    );
    String::from_utf8(Command::new(&executable).output().unwrap().stdout).unwrap()
}

/// What the second row says where its answer is not what the behavior declares.
fn not_held() -> String {
    format!("broken {} -1\n", native_status(AbortKind::EnsuresNotHeld))
}

/// What a row stands in with answers in the place of whatever answers the dependency, and its
/// answer is held once, by whoever holds what it replaced.
///
/// A dependency a host implements is held by the body that called for it, so what stands in for
/// the host is held there, as the host's answer is, and holds nothing itself.
#[test]
fn what_stands_in_for_a_host_is_held_by_the_body_that_called_for_it() {
    let mut document: Value = serde_json::from_str(ENSURES).unwrap();
    document["modules"][0]["examples"] = json!([row(0, 2, Some(5)), row(1, 2, Some(0))]);

    let ran = two_rows_of("m.twice", &[object_for(&document.to_string()).unwrap()]);

    assert_eq!(ran, format!("kept 0 10\n{}", not_held()));
}

/// A dependency with a body holds its own answer and its callers hold nothing, so what stands in
/// for the body holds what it answers, by the rules the body is held to. One that did not would
/// hand on an answer nobody held.
#[test]
fn what_stands_in_for_a_body_holds_its_answer_as_the_body_would_have() {
    let mut document: Value = serde_json::from_str(STANDING_IN).unwrap();
    document["modules"][0]["examples"] = json!([
        shrinking("lib.held", "shrunk", 0, 0),
        shrinking("lib.held", "shrunk", 1, 9)
    ]);

    let ran = two_rows_of(
        "lib.held.shrunk",
        &[object_for(&document.to_string()).unwrap()],
    );

    assert_eq!(ran, format!("kept 0 0\n{}", not_held()));
}

/// The same of a body another build declares: the rules are that build's, and its object offers
/// them to a row of this one standing in for its behavior.
#[test]
fn what_stands_in_for_another_builds_body_holds_its_answer_by_that_builds_rules() {
    let mut document: Value = serde_json::from_str(STANDING_IN_ELSEWHERE).unwrap();
    document["modules"][0]["examples"] = json!([
        shrinking("app.uses", "used", 0, 0),
        shrinking("app.uses", "used", 1, 9)
    ]);

    let ran = two_rows_of(
        "app.uses.used",
        &[
            object_for(&document.to_string()).unwrap(),
            object_for(STANDING_IN).unwrap(),
        ],
    );

    assert_eq!(ran, format!("kept 0 0\n{}", not_held()));
}
