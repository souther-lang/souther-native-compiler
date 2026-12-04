package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.NotBindable;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;

import java.nio.file.Path;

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
}
