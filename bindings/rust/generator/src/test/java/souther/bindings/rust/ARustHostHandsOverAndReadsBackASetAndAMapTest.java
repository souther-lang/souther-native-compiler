package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A Rust host hands a set over as a slice of its members and a map as a slice of its entries, each
 * a tuple of its key and its value, and is handed each back as a {@code Vec} of the same: the lists
 * a set and a map cross as. The library makes a set of what it is handed, two members that are one
 * being one. A map handed over under two keys that are one is refused with
 * {@code Failure::DuplicateKey}, whether it is an argument, a field a value is built with or what an
 * implementation answers, and the run goes on. The order one is handed back in is no order the
 * language says anything of, so the host sorts what it prints.
 */
class ARustHostHandsOverAndReadsBackASetAndAMapTest {

    private static final String TALLY = """
            module tally exposing ( Tally, sized, counted, total, tallied, heavy )

            data Tally = { tags: Set<String>, counts: Map<String, Int> }

            behavior sized : (s: Set<Int>) -> Int
            let sized (s) = Set.size(s)

            behavior counted : (words: List<String>) -> Map<String, Int>
            let counted (words) =
                List.fold((acc, w) -> Map.updateOrInsert(w, 1, n -> n + 1, acc), Map.empty, words)

            behavior total : (m: Map<String, Int>) -> Int
            let total (m) = Map.fold((acc, k, v) -> acc + v, 0, m)

            behavior tallied : (t: Tally) -> Int
            let tallied (t) = Set.size(t.tags) * 100 + Map.size(t.counts)

            behavior weighed : (n: Int) -> Map<String, Int>

            behavior heavy : (n: Int) -> Int
                depends on weighed
            let heavy (n, weighed) = Map.size(weighed(n))
            """;

    private static final String HOST = """
            use tally_binding::tally::behavior::{self, weighed};
            use tally_binding::tally::data::declared::Tally;
            use tally_binding::{Failure, HostError, Library, Run};

            /// Answers a map under the keys it is given, a and then the second.
            struct Weighing(&'static str);

            impl weighed::Behavior for Weighing {
                fn apply<'run>(&self, _run: &mut Run<'run>, n: i64) -> Result<Vec<(String, i64)>, HostError> {
                    Ok(vec![("a".to_owned(), n), (self.0.to_owned(), 1)])
                }
            }

            fn refused<T>(answered: Result<T, Failure>) -> String {
                match answered {
                    Err(Failure::DuplicateKey) => "refused".to_owned(),
                    Err(other) => format!("not refused: {other}"),
                    Ok(_) => "not refused".to_owned(),
                }
            }

            fn main() {
                let path = std::env::args().nth(1).expect("the library's path");
                // SAFETY: the library the binding was generated from.
                let library = unsafe { Library::load(&path) }.expect("the library loads");
                let apart = weighed::implement(&library, Weighing("b"));
                let twice = weighed::implement(&library, Weighing("a"));
                library
                    .run(|run| {
                        println!("sized: {}", behavior::sized::call(run, &[3, 1, 3, 2]).unwrap());
                        let words = ["b".to_owned(), "a".to_owned(), "b".to_owned()];
                        let mut counted = behavior::counted::call(run, &words).unwrap();
                        counted.sort();
                        println!("counted: {counted:?}");
                        let entries = [("a".to_owned(), 1), ("b".to_owned(), 2), ("c".to_owned(), 4)];
                        println!("total: {}", behavior::total::call(run, &entries).unwrap());
                        let entries = [("a".to_owned(), 1), ("b".to_owned(), 2), ("a".to_owned(), 5)];
                        println!("total of a key twice: {}", refused(behavior::total::call(run, &entries)));
                        let counts = [("k".to_owned(), 1), ("k".to_owned(), 2)];
                        println!("built with a key twice: {}", refused(Tally::new(run, &[], &counts)));
                        println!("heavy: {}", behavior::heavy::bind(&library, &apart).call(run, 5).unwrap());
                        println!("heavy of a key twice: {}", refused(behavior::heavy::bind(&library, &twice).call(run, 5)));
                        println!("then: {}", behavior::sized::call(run, &[1, 2]).unwrap());

                        let tags = ["y".to_owned(), "x".to_owned(), "y".to_owned()];
                        let counts = [("k".to_owned(), 1), ("j".to_owned(), 2)];
                        let held = Tally::new(run, &tags, &counts).unwrap().into_result().unwrap();
                        let mut tags = held.tags();
                        tags.sort();
                        println!("tags: {tags:?}");
                        println!("tallied: {}", behavior::tallied::call(run, held).unwrap());
                        println!("written: {}", Tally::encode(&held));
                    })
                    .unwrap();
            }
            """;

    private static final HostSuite.Scenario SCENARIO =
            RustHost.HOSTS.scenario(HOST, "tally-binding", TALLY);

    @Test
    void aSetAndAMapCrossAsSlicesOfWhatTheyHold() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo("""
                sized: 3
                counted: [("a", 1), ("b", 2)]
                total: 7
                total of a key twice: refused
                built with a key twice: refused
                heavy: 2
                heavy of a key twice: refused
                then: 2
                tags: ["x", "y"]
                tallied: 202
                written: {"tags":["x","y"],"counts":{"j":2,"k":1}}
                """);
    }
}
