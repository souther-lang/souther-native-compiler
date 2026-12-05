package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.BindingInput;
import souther.bindings.NotBindable;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A behavior a host implements is implemented through the trait and the type the generator writes
 * for it and nothing else. So where a name the generator writes for one is a type the model
 * already has in the module, the binding is refused, saying the behavior, the name and what has
 * it, and is never written with the behavior left out of what a host can reach.
 */
class ABehaviorWhoseTypeCannotBeNamedRefusesTheBindingTest {

    @Test
    void whatAHostImplementsIsNotLeftOut(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( PickImplementation, useIt )

                data PickImplementation = Int

                behavior pick : (n: Int) -> Int

                behavior useIt : (n: Int) -> Int
                    depends on pick
                let useIt (n, pick) = pick(n)
                """);

        assertThatThrownBy(() -> RustHost.generated(library, into.resolve("binding"), "m-binding"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("behavior `m.pick`")
                .hasMessageContaining("type `m.PickImplementation`")
                .hasMessageContaining("`PickImplementation`");
    }

    /**
     * A behavior that requires another is bound through its type and nothing else, so its type's
     * name being one written for another behavior refuses the binding, saying both behaviors.
     */
    @Test
    void whatAHostBindsIsNotLeftOut(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( pickImplementation )

                behavior pick : (n: Int) -> Int

                behavior pickImplementation : (n: Int) -> Int
                    depends on pick
                let pickImplementation (n, pick) = pick(n)
                """);

        assertThatThrownBy(() -> RustHost.generated(library, into.resolve("binding"), "m-binding"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("behavior `m.pick`")
                .hasMessageContaining("behavior `m.pickImplementation`")
                .hasMessageContaining("`PickImplementation`");
    }

    /**
     * A behavior another requires is handed over as its type and nothing else, so there its type
     * stands. Required by nothing a host can call, it is a function of its module whatever becomes
     * of its type: the type gives way to the one a host cannot go without, and the binding is
     * written.
     */
    @Test
    void whatAHostHandsOverIsNotLeftOutAndWhatItOnlyCallsGivesWay(@TempDir Path into)
            throws Exception {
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

        assertThatThrownBy(() -> RustHost.generated(library, into.resolve("required"), "m-binding"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("behavior `m.pick`")
                .hasMessageContaining("behavior `m.pickImplementation`");

        Generated generated = RustHost.generated(TestLibrary.withNoCallTo(library, "m", "outer"),
                into.resolve("binding"), "m-binding");

        StringBuilder written = new StringBuilder();
        for (Path file : generated.files()) {
            written.append(Files.readString(file));
        }
        assertThat(written.toString())
                .contains("pub trait Pick", "pub struct PickImplementation",
                        "pub fn pickImplementation<")
                .doesNotContain("pub fn outer");
    }
}
