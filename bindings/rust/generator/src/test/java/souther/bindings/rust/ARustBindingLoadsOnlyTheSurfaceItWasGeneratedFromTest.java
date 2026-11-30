package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two libraries whose models differ only in the order of a sum's cases have the same declarations,
 * the same functions under the same names and the same ABI generation, and number the cases
 * otherwise. A binding generated from one loads that one and refuses the other.
 */
class ARustBindingLoadsOnlyTheSurfaceItWasGeneratedFromTest {

    private static final String CASH_FIRST = """
            module pay exposing ( Cash, Card, Payment, chosen )

            data Cash
            data Card
            data Payment = Cash | Card

            behavior chosen : (n: Int) -> Payment
            let chosen (n) = if n > 0 then Cash else Card
            """;

    private static final String CARD_FIRST = CASH_FIRST.replace("Cash | Card", "Card | Cash");

    private static final String HOST = """
            use pay::{Library, LoadError};

            fn main() {
                for path in std::env::args().skip(1) {
                    // SAFETY: each is a library built by souther-native-compiler.
                    match unsafe { Library::load(&path) } {
                        Ok(_) => println!("loaded"),
                        Err(LoadError::Surface { .. }) => println!("refused"),
                        Err(other) => println!("error: {other}"),
                    }
                }
            }
            """;

    @Test
    void aLibraryOfAnotherOrderOfCasesIsRefused(@TempDir Path into) throws Exception {
        TestLibrary cashFirst = SoutherBindingTest.compile(into.resolve("a"), CASH_FIRST);
        TestLibrary cardFirst = SoutherBindingTest.compile(into.resolve("b"), CARD_FIRST);
        Path a = into.resolve("a.ffi.h");
        Path b = into.resolve("b.ffi.h");
        cashFirst.bindingInput().declarations().copyTo(a);
        cardFirst.bindingInput().declarations().copyTo(b);
        assertThat(Files.readString(a)).as("the declarations").isEqualTo(Files.readString(b));
        Generated binding = RustHost.generated(cashFirst, into.resolve("binding"), "pay");

        String said = RustHost.ran(into, binding, "pay", HOST,
                List.of(cashFirst.library().toString(), cardFirst.library().toString()));

        assertThat(said).isEqualTo("loaded\nrefused\n");
    }
}
