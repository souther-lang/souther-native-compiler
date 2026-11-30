package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a command answers is its standard output, and what it says beside, a warning, rustup
 * installing a toolchain, Go downloading a module, is its standard error. A script that read the two
 * as one read a warning as JSON that was not, or as an answer it did not give. So no script that
 * publishes or builds reads a command's standard error with what it answers: {@code 2>&1} does not
 * end a command substitution or feed a pipe, but in {@code said_if_it_fails}, which runs a command
 * for its status and keeps what it said only to say it. The verifications read what a publisher says
 * as the message it is, and are not held to this.
 */
class EveryAnswerAScriptReadsIsItsStandardOutputTest {

    private static final Pattern MERGED = Pattern.compile("2>&1\\s*(?:\\)|\\|(?!\\|)|\\|\\|\\s*true\\s*\\))");

    @Test
    void noAnswerIsReadWithWhatTheCommandSaysBeside() {
        List<String> merged = Scripts.commands().stream()
                .filter(it -> !it.script().getFileName().toString().startsWith("verify-"))
                .filter(it -> !it.function().equals("said_if_it_fails"))
                .filter(it -> MERGED.matcher(it.text()).find())
                .map(Scripts.Command::where)
                .toList();
        assertThat(merged).as("answers read with the standard error of the command that gave them").isEmpty();
    }
}
