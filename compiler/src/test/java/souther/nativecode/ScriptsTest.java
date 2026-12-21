package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What {@link Scripts} reads a script's lines as: each claim its Javadoc makes, on the fewest lines that show it. */
class ScriptsTest {

    /** Each form the shell reads otherwise than a line at a time, one to a case, its lines apart by a line break. */
    @ParameterizedTest
    @ValueSource(strings = {
        "a |\nb",
        "a && # c\nb",
        "a ||\nb",
        "a |&\nb",
        "a |& # c\nb",
        "a \\\n# c\nb",
        "a \\\n\nb",
        "echo \"`a`\"",
        "cat <<-A\n\tA",
        "cat <<A\n$(b)\nA",
        "cat <<'A'\nb",
        "cat <<END.txt\nEND.txt\nEND",
        "cat <<'END'.txt\nEND.txt\nEND",
        "cat <<'EN'D\nEND",
        "printf 'a"
    })
    void aFormReadOtherwiseThanTheShellReadsItIsRefused(String lines) {
        assertThatThrownBy(() -> Scripts.commands(Path.of("a.sh"), List.of(lines.split("\n", -1))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("a.sh:");
    }

    /**
     * A part is a simple command, cut at the operators outside quotes and groups, and not at a
     * redirection; a group's parts are its own, and its code is no part of its part's own.
     */
    @Test
    void aCommandIsCutIntoItsPartsAndItsGroupsIntoTheirs() {
        Scripts.Command command = one("A=x git commit -m 'a && b' && x=\"$(cd \"$d\" && b)\" 2>&1 | c >&2 &");
        assertThat(command.parts()).extracting(it -> it.own() + " " + it.operator())
                .containsExactly("A=x git commit -m 'a && b' &&", "x=\"$()\" 2>&1 |", "c >&2 &");
        assertThat(command.parts().get(1).groups().get(0).parts()).extracting(Scripts.Part::code)
                .containsExactly("cd \"$d\"", "b");
    }

    /** A quote or a group a line leaves open goes on with the next line, comments and all inside a quote. */
    @Test
    void aQuoteOrAGroupLeftOpenGoesOnWithTheNextLine() {
        assertThat(Scripts.commands(Path.of("a.sh"), List.of("x=\"$(jq '.a", "# b' \"$f\" # c", ")\"", "d")))
                .extracting(Scripts.Command::code)
                .containsExactly("x=\"$(jq '.a\n# b' \"$f\" \n)\"", "d");
    }

    /**
     * An or in a case's pattern, on a line after the case's, is no pipe, and the pattern no part; a
     * pattern that starts with esac is a pattern.
     */
    @Test
    void aCasesPatternIsNoPart() {
        assertThat(Scripts.commands(Path.of("a.sh"),
                List.of("case \"$x\" in", "    a | b) c | d ;;", "    esac.x) e ;;", "esac")).stream()
                .flatMap(it -> it.parts().stream()).map(it -> it.code() + " " + it.operator()))
                .containsExactly("case \"$x\" in ;", "c |", "d ;;", "e ;;", "esac ;");
    }

    /**
     * A backslash before a line break is dropped with it, as the shell drops it, and one in a
     * {@code $'...'} escapes a quote.
     */
    @Test
    void aWordIsReadAsTheShellJoinsAndQuotesIt() {
        assertThat(Scripts.commands(Path.of("a.sh"), List.of("cur\\", "l \"$u\" $'a\\'b' # c")))
                .extracting(Scripts.Command::code)
                .containsExactly("curl \"$u\" $'a\\'b'");
    }

    /**
     * A here document is the lines after its opener up to its word alone, and no code; a here-string
     * is none, nor is an opener in quotes or in a comment.
     */
    @Test
    void aHereDocumentIsNoCode() {
        assertThat(Scripts.commands(Path.of("a.sh"), List.of(
                "cat > f <<'A' # <<B", "$(b)", "  A", "A", "cat > g <<C", "${c}", "C", "shasum <<< 'jar' \"<<D\"", "D")))
                .extracting(Scripts.Command::code)
                .containsExactly("cat > f <<'A'", "cat > g <<C", "shasum <<< 'jar' \"<<D\"", "D");
    }

    @Test
    void aFunctionsLastCommandIsMarked() {
        assertThat(Scripts.commands(Path.of("a.sh"), List.of("f() {", "    a", "    b", "}", "c")))
                .extracting(it -> it.function() + " " + it.last())
                .containsExactly("f false", "f true", " false");
    }

    private static Scripts.Command one(String line) {
        List<Scripts.Command> commands = Scripts.commands(Path.of("a.sh"), List.of(line));
        assertThat(commands).hasSize(1);
        return commands.get(0);
    }
}
