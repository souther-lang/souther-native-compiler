package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a command answers is its standard output, and what it says beside, a warning, rustup
 * installing a toolchain, Go downloading a module, is its standard error. A script that read the two
 * as one read a warning as JSON that was not, or as an answer it did not give. So no script that
 * publishes or builds reads a command's standard error with what it answers: no part pipes the two
 * together, by {@code |&} or by a {@code 2>&1} that ends it before a pipe, and none in a command
 * substitution ends in {@code 2>&1}, but in {@code said_if_it_fails}, which runs a command for its
 * status and keeps what it said only to say it. The verifications read what a publisher says as the
 * message it is, and are not held to this.
 */
class EveryAnswerAScriptReadsIsItsStandardOutputTest {

    @Test
    void noAnswerIsReadWithWhatTheCommandSaysBeside() {
        assertThat(merged(Scripts.commands().stream()
                .filter(it -> !it.script().getFileName().toString().startsWith("verify-"))
                .filter(it -> !it.function().equals("said_if_it_fails"))
                .toList()))
                .as("answers read with the standard error of the command that gave them").isEmpty();
    }

    @Test
    void aMergeIsFoundByThePipeOrTheRedirectionThatMakesIt() {
        assertThat(merged(Scripts.commands(Path.of("a.sh"), List.of(
                "x=\"$(a |& b)\"", "y=\"$(c 2>&1; d)\"", "z=\"$(e 2>/dev/null)\"", "f 2>&1 >&2"))))
                .containsExactly("a.sh:1: x=\"$(a |& b)\"", "a.sh:2: y=\"$(c 2>&1; d)\"");
    }

    private static List<String> merged(List<Scripts.Command> commands) {
        return commands.stream().filter(it -> merges(it.parts(), false)).map(Scripts.Command::where).toList();
    }

    /** Whether a part of <parts>, which a substitution answers with where <answered>, or of a group, merges. */
    private static boolean merges(List<Scripts.Part> parts, boolean answered) {
        for (Scripts.Part part : parts) {
            boolean beside = part.own().endsWith("2>&1");
            if (part.operator().equals("|&") || (beside && (answered || part.operator().equals("|")))) {
                return true;
            }
            if (part.groups().stream().anyMatch(group -> merges(group.parts(), group.substitution() || answered))) {
                return true;
            }
        }
        return false;
    }
}
