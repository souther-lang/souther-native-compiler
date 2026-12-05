package souther.bindings.go;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.NotBindable;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The interface written for a union no declaration names is named by the generator, after the
 * union's members. A behavior answering the union is called through that interface and nothing
 * else, so where the name is a type's the binding is refused, saying both, and never written
 * with the behavior left out. The name is asked for where something the binding writes holds the
 * union: a union only a behavior out of a host's reach answers has no interface and takes no name.
 */
class ATypeWrittenForAUnionIsNamedWhereSomethingWrittenHoldsItTest {

    @Test
    void aBehaviorAnsweringAUnionIsNotLeftOutByTheInterfacesName(@TempDir Path into)
            throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( Owed, Settled, OwedOrSettled, charge )

                data Owed = Int
                data Settled
                data OwedOrSettled = Bool

                behavior charge : (paid: Int) -> Owed | Settled
                let charge (paid) = if paid > 0 then Settled else Owed(paid)
                """);

        assertThatThrownBy(() -> GoHost.generated(library, into.resolve("called"), "example.com/m"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("the union `m.Owed | m.Settled`")
                .hasMessageContaining("type `m.OwedOrSettled`")
                .hasMessageContaining("`OwedOrSettled`");

        Generated generated = GoHost.generated(library.withNoCallTo("m", "charge"),
                into.resolve("binding"), "example.com/m");

        StringBuilder written = new StringBuilder();
        for (Path file : generated.files()) {
            written.append(Files.readString(file));
        }
        assertThat(written.toString()).doesNotContain("func Charge(", "isOwedOrSettled");
    }
}
