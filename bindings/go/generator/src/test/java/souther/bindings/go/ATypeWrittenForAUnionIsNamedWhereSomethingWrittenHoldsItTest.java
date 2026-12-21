package souther.bindings.go;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The interface written for a union no declaration names is named by the generator, from the
 * union's members, and a host is offered it in a package of its own and as the {@code Result} of
 * the behavior that answers it: a type of the model's called what the members come to is written
 * beside it. It is written where something the binding writes holds the union: a union only a
 * behavior out of a host's reach answers has no interface.
 */
class ATypeWrittenForAUnionIsNamedWhereSomethingWrittenHoldsItTest {

    @Test
    void aTypeCalledWhatAUnionIsCalledIsWrittenBesideIt(@TempDir Path into)
            throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( Owed, Settled, OwedOrSettled, OneOf2_4Owed_7Settled, charge )

                data Owed = Int
                data Settled
                data OwedOrSettled = Bool
                data OneOf2_4Owed_7Settled = Bool

                behavior charge : (paid: Int) -> Owed | Settled
                let charge (paid) = if paid > 0 then Settled else Owed(paid)
                """);

        Generated called = GoHost.generated(library, into.resolve("called"), "example.com/m");

        assertThat(Files.readString(called.root().resolve("m/souther.go")))
                .contains("type OwedOrSettled = ", "type OneOf2_4Owed_7Settled = ");
        assertThat(Files.readString(called.root().resolve("m/data/shape/souther.go")))
                .contains("type OneOf2_4Owed_7Settled = ");
        assertThat(Files.readString(called.root().resolve("m/behavior/charge/souther.go")))
                .contains("type Result = ", "func Call(");

        Generated generated = GoHost.generated(library.withNoCallTo("m", "charge"),
                into.resolve("binding"), "example.com/m");

        StringBuilder written = new StringBuilder();
        for (Path file : generated.files()) {
            written.append(Files.readString(file));
        }
        assertThat(written.toString()).doesNotContain("func Call(", "isU_OneOf2_4Owed_7Settled");
        assertThat(generated.root().resolve("m/behavior")).doesNotExist();
    }
}
