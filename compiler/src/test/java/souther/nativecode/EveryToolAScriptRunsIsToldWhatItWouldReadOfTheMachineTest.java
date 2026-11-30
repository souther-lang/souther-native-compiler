package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A tool a script runs is told what it would otherwise take from the machine it runs on, where what
 * it took would change what the script does: a script passed on one machine and failed on another
 * for an Apple Python that writes no bytecode where the runners' does, and for a Git that guessed a
 * name on one runner and not on another. So every {@code python3} a script runs is run {@code -I},
 * reading nothing of the environment or the current directory, and {@code -B}, writing nothing beside
 * what it runs, which is in the clone; and every {@code curl} is run {@code -q} first, reading no
 * {@code .curlrc}. Git is held by {@link EveryCommandThatMakesOfObjectsRunsGitAloneTest}.
 */
class EveryToolAScriptRunsIsToldWhatItWouldReadOfTheMachineTest {

    private static final Pattern PYTHON = Pattern.compile("(?:^|[\\s;&|(\"])python3((?:\\s+-[A-Za-z]+)*)");

    private static final Pattern CURL = Pattern.compile("(?:^|[\\s;&|(\"])curl(\\s+\\S+)?");

    @Test
    void everyPythonIsIsolatedAndWritesNoBytecode() {
        assertThat(runs(PYTHON, flags -> flags.contains("I") && flags.contains("B")))
                .as("python3 run without -I and -B").isEmpty();
    }

    @Test
    void everyCurlReadsNoCurlrc() {
        assertThat(runs(CURL, first -> first.strip().equals("-q")))
                .as("curl run without -q first").isEmpty();
    }

    /** Every command running the tool {@code found} finds, where {@code holds} does not of what follows it. */
    private static List<String> runs(Pattern found, Predicate<String> holds) {
        List<String> failing = new ArrayList<>();
        for (Scripts.Command command : Scripts.commands()) {
            Matcher run = found.matcher(command.text());
            while (run.find()) {
                if (!holds.test(run.group(1) == null ? "" : run.group(1))) {
                    failing.add(command.where());
                }
            }
        }
        return failing;
    }
}
