package souther.bindings.go;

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
class AGoBindingLoadsOnlyTheSurfaceItWasGeneratedFromTest {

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
            package main

            import (
            	"errors"
            	"fmt"
            	"os"

            	"example.com/paybinding"

            	souther "github.com/souther-lang/souther-native-compiler/bindings/go/runtime"
            )

            func main() {
            	for _, path := range os.Args[1:] {
            		_, err := paybinding.Load(path)
            		var other *souther.SurfaceMismatch
            		switch {
            		case err == nil:
            			fmt.Println("loaded")
            		case errors.As(err, &other):
            			fmt.Println("refused")
            		default:
            			fmt.Println("error: " + err.Error())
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
        Generated binding = GoHost.generated(cashFirst, into.resolve("binding"),
                "example.com/paybinding");

        String said = GoHost.ran(into, binding, "example.com/paybinding", HOST,
                List.of(cashFirst.library().toString(), cardFirst.library().toString()));

        assertThat(said).isEqualTo("loaded\nrefused\n");
    }
}
