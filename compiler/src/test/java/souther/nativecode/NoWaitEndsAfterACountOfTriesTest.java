package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A wait for a process to be ready, a server to listen or a download to begin, that gives up after so
 * many tries gives up after so many seconds, and how many a machine takes is not this repository's to
 * say: a macOS runner's first Python took more than the ten seconds a verification gave it, and the
 * verification said the server did not start. So a wait lasts as long as what it waits for is
 * running, and ends when that stops; a step's timeout is what ends a wait for something that hangs.
 */
class NoWaitEndsAfterACountOfTriesTest {

    /** A loop over a count, by seq or a brace range, that sleeps before its done. */
    private static final Pattern COUNTED_WAIT = Pattern.compile(
            "\\bfor\\s+\\w+\\s+in\\s+(?:\\$\\(seq\\b[^)]*\\)|\\{\\d+\\.\\.\\d+\\})\\s*;?\\s*do\\b(?:(?!\\bdone\\b).)*\\bsleep\\b",
            Pattern.DOTALL);

    @Test
    void noScriptGivesUpAWaitAfterACountOfTries() {
        List<String> counted = new ArrayList<>();
        for (Path script : Scripts.shell()) {
            if (COUNTED_WAIT.matcher(read(script)).find()) {
                counted.add(script.getFileName().toString());
            }
        }
        for (Workflow workflow : Workflow.everyOne()) {
            for (Workflow.Step step : workflow.steps()) {
                if (COUNTED_WAIT.matcher(step.run()).find()) {
                    counted.add(step.where());
                }
            }
        }
        assertThat(counted).as("waits that give up after a count of tries").isEmpty();
    }

    private static String read(Path script) {
        try {
            return Files.readString(script);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
