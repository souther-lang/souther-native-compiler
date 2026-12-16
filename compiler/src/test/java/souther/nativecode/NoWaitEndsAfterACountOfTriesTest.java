package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A wait on a process a script started, for a server to listen or a download to begin, is two
 * questions with two owners. Whether what it waits for is ready, or has stopped, is the script's to
 * ask, and it asks for as long as that is running. How long a step may take is the workflow's to
 * say, as the step's {@code timeout-minutes}, where it is said once for the step and ends a wait on
 * what hangs.
 *
 * <p>A script that gives up after a count of tries says the second in place of the workflow, and
 * says it for a machine it has not seen: a macOS runner's first Python took more than the ten
 * seconds a verification gave it, and the verification said the server did not start. So no
 * script counts its tries, and every step that runs a script that waits on a process, directly or
 * through another script, says how long it may take.
 */
class NoWaitEndsAfterACountOfTriesTest {

    /** A loop over a count, by seq or a brace range, that sleeps before its done. */
    private static final Pattern COUNTED_WAIT = Pattern.compile(
            "\\bfor\\s+\\w+\\s+in\\s+(?:\\$\\(seq\\b[^)]*\\)|\\{\\d+\\.\\.\\d+\\})\\s*;?\\s*do\\b(?:(?!\\bdone\\b).)*\\bsleep\\b",
            Pattern.DOTALL);

    /** A wait on a process: asking whether it is still running. */
    private static final Pattern WAITS_ON_A_PROCESS = Pattern.compile("\\bkill\\s+-0\\b");

    @Test
    void noScriptGivesUpAWaitAfterACountOfTries() {
        List<String> counted = new ArrayList<>();
        for (Path script : Scripts.shell()) {
            if (COUNTED_WAIT.matcher(Scripts.code(script)).find()) {
                counted.add(script.getFileName().toString());
            }
        }
        for (Workflow workflow : Workflow.everyOne()) {
            for (Workflow.Step step : workflow.steps()) {
                if (COUNTED_WAIT.matcher(Scripts.code(step.run())).find()) {
                    counted.add(step.where());
                }
            }
        }
        assertThat(counted).as("waits that give up after a count of tries").isEmpty();
    }

    @Test
    void everyStepThatWaitsOnAProcessSaysHowLongItMayTake() {
        Set<String> waiting = scriptsThatWait();
        assertThat(waiting).as("scripts that wait on a process").isNotEmpty();

        List<String> unbounded = new ArrayList<>();
        for (Workflow workflow : Workflow.everyOne()) {
            for (Workflow.Step step : workflow.steps()) {
                String runs = Scripts.code(step.run());
                boolean waits = waiting.stream().anyMatch(runs::contains);
                if (waits && !step.yaml().containsKey("timeout-minutes")) {
                    unbounded.add(step.where());
                }
            }
        }
        assertThat(unbounded).as("steps that run a wait on a process and say no timeout-minutes").isEmpty();
    }

    /**
     * The scripts that wait on a process, and the ones that run them, by name: a command, not a
     * comment, of one names the other.
     */
    private static Set<String> scriptsThatWait() {
        Set<String> waiting = new LinkedHashSet<>();
        for (Scripts.Command command : Scripts.commands()) {
            if (WAITS_ON_A_PROCESS.matcher(command.text()).find()) {
                waiting.add(command.script().getFileName().toString());
            }
        }
        int before;
        do {
            before = waiting.size();
            for (Scripts.Command command : Scripts.commands()) {
                if (waiting.stream().anyMatch(command.text()::contains)) {
                    waiting.add(command.script().getFileName().toString());
                }
            }
        } while (waiting.size() > before);
        return waiting;
    }
}
