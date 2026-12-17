package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A function that ends the script where it cannot do what it says ends only the subshell it runs
 * in, so called in a command substitution it ends the script only where the shell is told how the
 * substitution ended. That is an assignment of its own, which set -e ends the script with, or whose
 * status a condition or a list reads ({@code x="$(f)" || fail}). Anywhere else, an argument of
 * {@code [}, of {@code case}, of another command, what it printed before it ended, nothing, goes on
 * as if it were its answer: {@code [ "$(ended_with x)" != 0 ]} held a run that left no account to
 * have failed, and {@code refused ... "$(runtime_commit ...)"} would have checked HEAD where the
 * commit could not be made. So every command substitution that runs a function that ends the
 * script, or calls one that does, is the whole of the right of an assignment that is a simple
 * command of its own, and not run apart by {@code &}, where nothing reads how it ended. A here
 * document substitutes no command: {@link Scripts} refuses one that does.
 */
class EveryFunctionThatEndsAScriptIsCalledWhereItCanTest {

    /** A simple command that is an assignment of one substitution and nothing else, as its own words say it. */
    private static final Pattern WHOLE_OF_AN_ASSIGNMENT = Pattern.compile(
            "(?:if\\s+(?:!\\s+)?)?[A-Za-z_][A-Za-z0-9_]*=\"\\$\\(\\)\"");

    @Test
    void everyFunctionThatEndsTheScriptIsCalledAsTheWholeOfAnAssignment() {
        assertThat(misplaced(Scripts.commands()))
                .as("functions that end the script, substituted where their ending is not read").isEmpty();
    }

    /** Each substitution is asked of apart from another that the same command makes. */
    @Test
    void aSubstitutionIsAskedOfApartFromTheOtherOfItsCommand() {
        assertThat(misplaced(Scripts.commands(Path.of("a.sh"), List.of(
                "f() {",
                "    exit 1",
                "}",
                "r=\"$(f)\" && echo \"$(f)\"",
                "s=\"$(f)\" || echo \"$s\"",
                "t=\"$(f)\" &"))))
                .containsExactly("a.sh:4: r=\"$(f)\" && echo \"$(f)\"", "a.sh:6: t=\"$(f)\" &");
    }

    /**
     * A call is a command a part runs, as {@link Scripts} reads it: a case's pattern that says a
     * function's name, a word in quotes, and a command after {@code if} or {@code while} are each what
     * the shell takes them for.
     */
    @Test
    void aCallIsACommandThatRunsAndNoWordThatSaysTheName() {
        assertThat(misplaced(Scripts.commands(Path.of("a.sh"), List.of(
                "f() {",
                "    exit 1",
                "}",
                "g() {",
                "    case \"$1\" in",
                "        f) echo 'f is said' ;;",
                "    esac",
                "}",
                "h() {",
                "    if f; then :; fi",
                "}",
                "echo \"$(g f)\"",
                "echo \"$(h)\""))))
                .containsExactly("a.sh:13: echo \"$(h)\"");
    }

    /** Where a part of <commands> substitutes a function that ends the script and is more than its assignment. */
    private static List<String> misplaced(List<Scripts.Command> commands) {
        Map<String, List<Scripts.Part>> bodies = new HashMap<>();
        for (Scripts.Command command : commands) {
            if (!command.function().isEmpty()) {
                bodies.computeIfAbsent(command.function(), it -> new ArrayList<>()).addAll(command.everyPart());
            }
        }
        Set<String> ending = new HashSet<>();
        bodies.forEach((name, body) -> {
            if (body.stream().anyMatch(it -> it.command().equals("exit"))) {
                ending.add(name);
            }
        });
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<String, List<Scripts.Part>> function : bodies.entrySet()) {
                if (!ending.contains(function.getKey())
                        && function.getValue().stream().anyMatch(it -> ending.contains(it.command()))) {
                    grew = ending.add(function.getKey());
                }
            }
        }
        List<String> misplaced = new ArrayList<>();
        for (Scripts.Command command : commands) {
            for (Scripts.Part part : command.everyPart()) {
                boolean substitutes = part.groups().stream()
                        .anyMatch(group -> group.substitution() && runs(group.parts(), ending));
                if (substitutes && !(part.groups().size() == 1 && !part.background()
                        && WHOLE_OF_AN_ASSIGNMENT.matcher(part.own()).matches())) {
                    misplaced.add(command.where());
                }
            }
        }
        return misplaced;
    }

    /** Whether one of <parts>, or of a subshell one of them runs, runs one of <names>. */
    private static boolean runs(List<Scripts.Part> parts, Set<String> names) {
        for (Scripts.Part part : parts) {
            if (names.contains(part.command()) || part.groups().stream()
                    .anyMatch(group -> !group.substitution() && runs(group.parts(), names))) {
                return true;
            }
        }
        return false;
    }
}
