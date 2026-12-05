package souther.bindings.go;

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
 * A behavior written as a type is implemented, bound and called through that type and nothing
 * else. So where a name the generator writes for one is a name the model already has in the
 * package, the binding is refused, saying the behavior, the name and what has it, and is never
 * written with the behavior left out of what a host can reach.
 */
class ABehaviorWhoseTypesCannotBeNamedRefusesTheBindingTest {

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

        assertThatThrownBy(() -> GoHost.generated(library, into.resolve("binding"), "example.com/m"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("behavior `m.pick`")
                .hasMessageContaining("type `m.PickImplementation`")
                .hasMessageContaining("`PickImplementation`");
    }

    @Test
    void whatAHostBindsAndCallsIsNotLeftOut(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( BindUseIt, useIt )

                data BindUseIt = Int

                behavior pick : (n: Int) -> Int

                behavior useIt : (n: Int) -> Int
                    depends on pick
                let useIt (n, pick) = pick(n)
                """);

        assertThatThrownBy(() -> GoHost.generated(library, into.resolve("binding"), "example.com/m"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("behavior `m.useIt`")
                .hasMessageContaining("type `m.BindUseIt`");
    }

    /** Two behaviors written under one name are refused as a behavior and a type are, saying both. */
    @Test
    void twoBehaviorsWrittenUnderOneNameAreBothSaid(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( pick )

                behavior pickBound : (n: Int) -> Int

                behavior pick : (n: Int) -> Int
                    depends on pickBound
                let pick (n, pickBound) = pickBound(n)
                """);

        assertThatThrownBy(() -> GoHost.generated(library, into.resolve("binding"), "example.com/m"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("behavior `m.pick`")
                .hasMessageContaining("behavior `m.pickBound`")
                .hasMessageContaining("`PickBound`");
    }

    /**
     * A behavior is written as a type where a behavior a host can call requires it, and not where
     * the manifest only says one does: required by nothing a host reaches, it is a function, and
     * the name its type would have had is the model's to use.
     */
    @Test
    void whatOnlyABehaviorOutOfReachRequiresHasNoTypeToName(@TempDir Path into) throws Exception {
        BindingInput library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( CalculateBound, calculate, process )

                data CalculateBound = Int

                behavior pick : (n: Int) -> Int

                behavior calculate : (n: Int) -> Int
                    depends on pick
                let calculate (n, pick) = pick(n)

                behavior process : (n: Int) -> Int
                    depends on calculate
                let process (n, calculate) = calculate(n)
                """).constructedFromNothing("m", "calculate");

        assertThatThrownBy(() -> GoHost.generated(library, into.resolve("required"), "example.com/m"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("behavior `m.calculate`")
                .hasMessageContaining("type `m.CalculateBound`");

        Generated generated = GoHost.generated(TestLibrary.withNoCallTo(library, "m", "process"),
                into.resolve("binding"), "example.com/m");

        StringBuilder written = new StringBuilder();
        for (Path file : generated.files()) {
            written.append(Files.readString(file));
        }
        assertThat(written.toString()).contains("func Calculate(").doesNotContain("BindCalculate");
    }
}
