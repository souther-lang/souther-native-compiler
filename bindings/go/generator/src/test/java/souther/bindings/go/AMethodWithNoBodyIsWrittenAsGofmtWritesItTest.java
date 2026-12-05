package souther.bindings.go;

import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.nativecode.Generated;



import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The method that marks a member of a union has no body, and gofmt keeps its braces on the line of
 * its header only where the header is shorter than 100 bytes. A member of the union's own package is
 * marked on its own type; a primitive is held by a type named after the union and the member, which
 * is where a long header comes from. The names here put the header of the Int member's at 99 bytes
 * and the Bool member's at 100, so both sides are held: gofmt is run over what was generated and
 * would split a header of 100 written on one line; and one of 99 is on one line, which gofmt would
 * also leave split, so it is read. Nothing is built or run: what is held is the text, which is what
 * the host tests build.
 */
class AMethodWithNoBodyIsWrittenAsGofmtWritesItTest {

    // The union is U_OneOf3_Bool_Int_22SettledAfterManyTrying, 42 bytes, and a primitive member's
    // header is `func (` + union + member + `) is` + union + `()`: 15 + 84 = 99 for Int, 100 for Bool.
    private static final String LEDGER = """
            module ledger exposing ( SettledAfterManyTrying, attempt )

            data SettledAfterManyTrying

            behavior attempt : (tries: Int) -> Bool | Int | SettledAfterManyTrying
            let attempt (tries) =
                if tries > 9 then SettledAfterManyTrying
                else if tries > 5 then true
                else tries
            """;

    @Test
    void aHeaderOfOneHundredBytesHasItsBracesOnTwoLines(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), LEDGER);

        Generated binding = GoHost.generated(library, into.resolve("binding"), "example.com/books");

        GoHost.formatted(binding);
        String module = Files.readString(into.resolve("binding/internal/model/ledger/module.go"), StandardCharsets.UTF_8);
        assertThat(module)
                .contains("func (U_OneOf3_Bool_Int_22SettledAfterManyTryingInt)"
                        + " isU_OneOf3_Bool_Int_22SettledAfterManyTrying() {}\n")
                .contains("func (U_OneOf3_Bool_Int_22SettledAfterManyTryingBool)"
                        + " isU_OneOf3_Bool_Int_22SettledAfterManyTrying() {\n}\n")
                .contains("func (T22_SettledAfterManyTrying) isU_OneOf3_Bool_Int_22SettledAfterManyTrying() {}\n");
    }
}
