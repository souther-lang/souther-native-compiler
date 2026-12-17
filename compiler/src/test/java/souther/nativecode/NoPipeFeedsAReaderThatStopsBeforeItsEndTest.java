package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A command that reads a pipe and stops before its end, {@code head}, {@code grep -q} or {@code -m}
 * or {@code -l}, {@code sed} that quits, {@code read}, closes the pipe while what writes it may have
 * more to write. That writer is killed by SIGPIPE, and under {@code pipefail}, which every script
 * sets and every {@code shell: bash} step runs with, the pipeline fails with it: a script stopped
 * by {@code set -e} where nothing went wrong, a condition read as false, an answer never printed.
 * Whether it happens is a race on how much is written, so it passes on what is small and fails on
 * what grew: a list of 307 downloaded directories printed whole, and one of thousands killed the
 * step that was to save them.
 *
 * <p>So what such a reader reads is given it whole, as a here-string or a file, or what it answers
 * is asked of the shell itself: {@code [[ ]]} for whether a text holds another,
 * {@code ${text%%$'\n'*}} for a first line. What is asked here is the forms the scripts and steps of
 * this repository write such a pipe in, read by a pattern of what each command and each step's
 * {@code run} says, and not every way the shell could be told to run one.
 */
class NoPipeFeedsAReaderThatStopsBeforeItsEndTest {

    /**
     * A pipe, not an or, then any space, line breaks and continued lines, and {@code command}, into a
     * reader that stops before the end: head, read, grep asked whether, for so many, or for the files
     * that hold, and sed told to quit.
     */
    private static final Pattern INTO_A_READER_THAT_STOPS = Pattern.compile(
            "(?<![|])\\|(?![|])(?:\\s|\\\\\\n)*(?:command\\s+)?(?:head\\b|read\\b"
                    + "|grep\\b[^|]*\\s-(?:-quiet|-silent|-max-count|-files-with|[A-Za-z]*[qlmL])"
                    + "|sed\\b[^|]*[;{'0-9]\\s*q\\s*[;}'])");

    @Test
    void noScriptPipesIntoAReaderThatStopsBeforeItsEnd() {
        List<String> stopping = new ArrayList<>();
        for (Scripts.Command command : Scripts.commands()) {
            if (stops(command.code())) {
                stopping.add(command.where());
            }
        }
        for (Workflow workflow : Workflow.everyOne()) {
            for (Workflow.Step step : workflow.steps()) {
                if (stops(Scripts.code(step.run()))) {
                    stopping.add(step.where());
                }
            }
        }
        assertThat(stopping).as("pipes into a reader that may stop before what writes them has written all").isEmpty();
    }

    /** What the pattern is to find, in the ways the scripts write it, and the forms that read to the end. */
    @ParameterizedTest
    @ValueSource(strings = {
        "printf '%s\\n' \"$records\" | head -n 20 >&2",
        "if ! printf '%s' \"$v\" | grep -Eq '^[0-9]+$'; then",
        "find . | sed -n '/x/{p;q;}'",
        "git ls-remote o | read first",
        "find \"$repository\" |\n    command head -n 1",
        "find \"$repository\" | \\\n    head -n 1"
    })
    void aPipeIntoAReaderThatStopsIsFound(String command) {
        assertThat(stops(command)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "head -n 20 <<< \"$records\" >&2",
        "grep -qx parent <<< \"$artifacts\" || stop",
        "printf '%s\\n' \"$said\" | cut -f 1 || stop_because x",
        "printf '%s\\n' \"$x\" | while IFS= read -r line; do :; done",
        "a || head -1 f",
        "find . | sed -n 's/q/x/p'"
    })
    void whatReadsToTheEndIsNotFound(String command) {
        assertThat(stops(command)).isFalse();
    }

    /**
     * A pipe a line ends in goes on with the next line, past a comment between, so a script that
     * writes one there is read so.
     */
    @Test
    void aPipeThatEndsALineIsReadWithTheLineItGoesOnWith() {
        List<Scripts.Command> commands = Scripts.commands(Path.of("a.sh"),
                List.of("find \"$repository\" |", "    # The first.", "    command head -n 1 > \"$first\""));
        assertThat(commands).hasSize(1);
        assertThat(stops(commands.get(0).code())).isTrue();
    }

    private static boolean stops(String text) {
        return INTO_A_READER_THAT_STOPS.matcher(text).find();
    }
}
