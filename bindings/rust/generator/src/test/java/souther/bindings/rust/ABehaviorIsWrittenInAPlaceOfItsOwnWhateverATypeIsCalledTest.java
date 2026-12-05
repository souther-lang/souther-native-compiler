package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.BindingInput;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a host implements a behavior through, binds it through and calls is written in a module of
 * the behavior's own name ({@code behavior::pick}), under names that are the same for every
 * behavior: {@code Behavior}, {@code Implementation}, {@code implement}, {@code Bound},
 * {@code bind} and {@code call}. No name of the model's is in that module, so a type or a behavior
 * called what a behavior is called and {@code Implementation} after it is written beside it, and
 * a host reaches both.
 */
class ABehaviorIsWrittenInAPlaceOfItsOwnWhateverATypeIsCalledTest {

    /** A type called what a behavior is called with a capital and {@code Implementation} after it. */
    private static final String TYPED = """
            module m exposing ( PickImplementation, useIt )

            data PickImplementation = Int

            behavior pick : (n: Int) -> Int

            behavior useIt : (n: Int) -> Int
                depends on pick
            let useIt (n, pick) = pick(n) + 1
            """;

    /** A behavior called what another is called with {@code Implementation} after it. */
    private static final String BEHAVED = """
            module n exposing ( pickImplementation )

            behavior pick : (n: Int) -> Int

            behavior pickImplementation : (n: Int) -> Int
                depends on pick
            let pickImplementation (n, pick) = pick(n) + 2
            """;

    private static final String HOST = """
            use naming::m::behavior::{pick, useIt};
            use naming::m::data::declared::PickImplementation;
            use naming::n;
            use naming::{HostError, Library, Run};

            struct Doubled;

            impl pick::Behavior for Doubled {
                fn apply<'run>(&self, _run: &mut Run<'run>, n: i64) -> Result<i64, HostError> {
                    Ok(n * 2)
                }
            }

            impl n::behavior::pick::Behavior for Doubled {
                fn apply<'run>(&self, _run: &mut Run<'run>, n: i64) -> Result<i64, HostError> {
                    Ok(n * 2)
                }
            }

            fn main() {
                let path = std::env::args().nth(1).expect("the library's path");
                // SAFETY: the library the binding was generated from.
                let library = unsafe { Library::load(&path) }.expect("the library loads");
                let picked: pick::Implementation<'_> = pick::implement(&library, Doubled);
                let used: useIt::Bound<'_> = useIt::bind(&library, &picked);
                let picked_again = n::behavior::pick::implement(&library, Doubled);
                let implemented: n::behavior::pickImplementation::Bound<'_> =
                    n::behavior::pickImplementation::bind(&library, &picked_again);
                library
                    .run(|run| {
                        println!("useIt: {}", used.call(run, 3).unwrap());
                        println!("pickImplementation: {}", implemented.call(run, 3).unwrap());
                        let held: naming::m::PickImplementation<'_> =
                            PickImplementation::new(run, 2).unwrap().into_result().unwrap();
                        println!("PickImplementation: {}", held.value());
                    })
                    .unwrap();
            }
            """;

    private static final HostSuite.Scenario SCENARIO =
            RustHost.HOSTS.scenario(HOST, "naming", TYPED, BEHAVED);

    @Test
    void aHostReachesABehaviorAndWhatIsCalledAsItsImplementationWouldBe() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo("""
                useIt: 7
                pickImplementation: 8
                PickImplementation: 2
                """);
    }

    /**
     * A behavior another requires is handed over as what {@code bind} answers, so one that
     * requires nothing itself is bound to nothing where another requires it. Required by nothing a
     * host can call, it is the {@code call} of its place and binds nothing.
     */
    @Test
    void aBehaviorRequiringNothingIsBoundWhereAnotherRequiresItAndOnlyCalledOtherwise(
            @TempDir Path into) throws Exception {
        BindingInput library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( pickImplementation, outer )

                behavior pick : (n: Int) -> Int

                behavior pickImplementation : (n: Int) -> Int
                    depends on pick
                let pickImplementation (n, pick) = pick(n)

                behavior outer : (n: Int) -> Int
                    depends on pickImplementation
                let outer (n, pickImplementation) = pickImplementation(n)
                """).constructedFromNothing("m", "pickImplementation");

        String required = written(RustHost.generated(library, into.resolve("required"), "m-binding"));

        assertThat(place(required, "pick")).contains("pub trait Behavior {",
                "pub struct Implementation<'a> {", "pub fn implement<'a>(");
        assertThat(place(required, "pickImplementation"))
                .contains("pub fn bind<'a>(library: &'a crate::Library) -> Bound<'a> {",
                        "pub fn call<'run>(&self, ");
        assertThat(place(required, "outer")).contains("pub fn bind<'a>(library: &'a crate::Library,"
                + " pickImplementation: &'a crate::m::behavior::pickImplementation::Bound<'_>)");

        String called = written(RustHost.generated(TestLibrary.withNoCallTo(library, "m", "outer"),
                into.resolve("binding"), "m-binding"));

        assertThat(place(called, "pick")).contains("pub trait Behavior {",
                "pub struct Implementation<'a> {");
        assertThat(place(called, "pickImplementation")).contains("pub fn call<'run>(run: ")
                .doesNotContain("pub struct Bound", "pub fn bind");
        assertThat(called).doesNotContain("pub mod outer {");
    }

    /** What {@code written} has in the module of the behavior {@code name}, up to the next one. */
    private static String place(String written, String name) {
        int from = written.indexOf("\n    pub mod " + name + " {");
        assertThat(from).as("the place of the behavior %s", name).isNotNegative();
        int next = written.indexOf("\n    }\n", from);
        return written.substring(from, next);
    }

    private static String written(Generated generated) throws IOException {
        StringBuilder written = new StringBuilder();
        for (Path file : generated.files()) {
            written.append(Files.readString(file));
        }
        return written.toString();
    }
}
