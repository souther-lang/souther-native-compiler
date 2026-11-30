package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A tool a script runs is told what it would otherwise take from the machine it runs on, where what
 * it took would change what the script does: a script passed on one machine and failed on another
 * for an Apple Python that writes no bytecode where the runners' does, and for a Git that guessed a
 * name on one runner and not on another. So every {@code python3} a script runs is run {@code -I},
 * reading nothing of the environment or the current directory, and {@code -B}, writing nothing beside
 * what it runs, which is in the clone; and every {@code curl} is run {@code -q} first, reading no
 * {@code .curlrc}. A command is read across the lines a trailing backslash joins.
 */
class EveryToolAScriptRunsIsToldWhatItWouldReadOfTheMachineTest {

    private static final Pattern PYTHON = Pattern.compile("(?:^|[\\s;&|(\"])python3((?:\\s+-[A-Za-z]+)*)");

    private static final Pattern CURL = Pattern.compile("(?:^|[\\s;&|(\"])curl(\\s+\\S+)?");

    @Test
    void everyPythonIsIsolatedAndWritesNoBytecode() throws IOException {
        assertThat(commands(PYTHON, (all, flags) -> flags.contains("I") && flags.contains("B")))
                .as("python3 run without -I and -B").isEmpty();
    }

    @Test
    void everyCurlReadsNoCurlrc() throws IOException {
        assertThat(commands(CURL, (all, first) -> first.strip().equals("-q")))
                .as("curl run without -q first").isEmpty();
    }

    /** Every command of a shell script in {@code scripts} where {@code found} finds a tool run, and its first group does not hold. */
    private static List<String> commands(Pattern found, BiPredicate<String, String> holds) throws IOException {
        List<String> failing = new ArrayList<>();
        try (Stream<Path> scripts = Files.list(Repository.file("scripts"))) {
            for (Path script : scripts.filter(Files::isRegularFile)
                    .filter(it -> !it.getFileName().toString().endsWith(".py")).sorted().toList()) {
                List<String> lines = Files.readAllLines(script, StandardCharsets.UTF_8);
                StringBuilder command = new StringBuilder();
                int from = 0;
                for (int at = 0; at < lines.size(); at++) {
                    String line = lines.get(at);
                    if (command.isEmpty()) {
                        from = at;
                        if (line.strip().startsWith("#")) {
                            continue;
                        }
                    }
                    if (line.endsWith("\\")) {
                        command.append(line, 0, line.length() - 1).append(' ');
                        continue;
                    }
                    command.append(line);
                    String whole = command.toString();
                    command.setLength(0);
                    Matcher run = found.matcher(whole);
                    while (run.find()) {
                        String group = run.group(1) == null ? "" : run.group(1);
                        if (!holds.test(whole, group)) {
                            failing.add(script.getFileName() + ":" + (from + 1) + ": " + whole.strip());
                        }
                    }
                }
            }
        }
        return failing;
    }
}
