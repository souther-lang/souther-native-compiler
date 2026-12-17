package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** What {@link Scripts} reads a script's lines as: each claim its Javadoc makes, on the fewest lines that show it. */
class ScriptsTest {

    @Test
    void aCommandAnOperatorContinuesGoesOnPastACommentAndABlankLine() {
        assertThat(read("a | # first", "    # second", "", "    b &&", "    c", "d"))
                .containsExactly("1 a |\n    b &&\n    c", "6 d");
    }

    @Test
    void aCommentLineEndsACommandABackslashContinues() {
        assertThat(read("a \\", "# comment", "b")).containsExactly("1 a", "3 b");
    }

    @Test
    void aLineInAnOpenQuoteIsCodeWhateverItStartsWith() {
        assertThat(read("printf 'a", "# b' # c")).containsExactly("1 printf 'a\n# b'");
    }

    /** A document is read after the line that opens it, and the command goes on after it. */
    @Test
    void aHereDocumentIsReadApartFromTheCodeItInterrupts() {
        List<Scripts.Command> commands = Scripts.commands(Path.of("a.sh"),
                List.of("cat <<'A' - <<-B &&", "a", "A", "b", "\tB", "git -C r fetch", "c"));
        assertThat(commands).extracting(Scripts.Command::code, Scripts.Command::document)
                .containsExactly(tuple("cat <<'A' - <<-B &&\ngit -C r fetch", "a\nb"), tuple("c", ""));
    }

    @Test
    void aHereStringOrAQuotedOrCommentedOpenerIsNoDocument() {
        assertThat(read("shasum <<< 'jar'", "echo \"<<jar\" # <<jar", "jar")).hasSize(3);
    }

    @Test
    void aFunctionsLastCommandIsMarked() {
        assertThat(Scripts.commands(Path.of("a.sh"), List.of("f() {", "    a", "    b", "}", "c")))
                .extracting(it -> it.function() + " " + it.last())
                .containsExactly("f false", "f true", " false");
    }

    /** Each command of <lines> as its line and its code. */
    private static List<String> read(String... lines) {
        return Scripts.commands(Path.of("a.sh"), List.of(lines)).stream().map(it -> it.line() + " " + it.code()).toList();
    }
}
