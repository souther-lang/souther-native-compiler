package souther.bindings.go;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.NotBindable;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;

import java.nio.file.Path;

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
}
