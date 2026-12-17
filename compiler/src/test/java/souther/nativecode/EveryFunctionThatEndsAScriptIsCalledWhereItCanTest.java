package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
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
 * commit could not be made. So every command substitution of a function that ends the script, or
 * calls one that does, is the whole of the right of an assignment.
 */
class EveryFunctionThatEndsAScriptIsCalledWhereItCanTest {

    private static final Pattern ENDS = Pattern.compile("(?:^|[\\s;&|(])exit\\b");

    /** A name run as a command: at the start of one, after what may come before a command's name. */
    private static final Pattern RUN = Pattern.compile(
            "(?:^|[;&|(]|\\$\\()\\s*(?:(?:if|then|else|elif|do|while|until|!)\\s+)*"
                    + "(?:[A-Za-z_][A-Za-z0-9_]*=\\S*\\s+)*([A-Za-z_][A-Za-z0-9_]*)");

    @Test
    void everyFunctionThatEndsTheScriptIsCalledAsTheWholeOfAnAssignment() {
        List<Scripts.Command> commands = Scripts.commands();
        Map<String, List<String>> bodies = new HashMap<>();
        for (Scripts.Command command : commands) {
            if (!command.function().isEmpty()) {
                bodies.computeIfAbsent(command.function(), it -> new ArrayList<>()).add(command.code());
            }
        }
        Set<String> ending = new HashSet<>();
        bodies.forEach((name, body) -> {
            if (body.stream().anyMatch(it -> ENDS.matcher(it).find())) {
                ending.add(name);
            }
        });
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<String, List<String>> function : bodies.entrySet()) {
                if (!ending.contains(function.getKey()) && function.getValue().stream().anyMatch(it -> calls(it, ending))) {
                    grew = ending.add(function.getKey());
                }
            }
        }
        List<String> misplaced = new ArrayList<>();
        // Each name's pattern compiled once, and not once for every command it is looked for in.
        for (String name : ending) {
            Pattern substitution = Pattern.compile(
                    "\\$\\(\\s*\\(?\\s*(?:[A-Za-z_][A-Za-z0-9_]*=\\S*\\s+)*" + Pattern.quote(name) + "(?:\\s|\\))");
            for (Scripts.Command command : commands) {
                // A substitution in a document runs where the document is unquoted, and is never
                // the whole of an assignment.
                if ((substitution.matcher(command.code()).find() && !wholeOfAnAssignment(command.code(), name))
                        || substitution.matcher(command.document()).find()) {
                    misplaced.add(command.where());
                }
            }
        }
        assertThat(misplaced).as("functions that end the script, substituted where their ending is not read")
                .isEmpty();
    }

    private static boolean calls(String text, Set<String> names) {
        Matcher run = RUN.matcher(text);
        while (run.find()) {
            if (names.contains(run.group(1))) {
                return true;
            }
        }
        return false;
    }

    private static boolean wholeOfAnAssignment(String text, String name) {
        return Pattern.compile("^\\s*(?:if\\s+(?:!\\s+)?)?[A-Za-z_][A-Za-z0-9_]*=\"\\$\\("
                        + "(?:[A-Za-z_][A-Za-z0-9_]*=\\S*\\s+)*" + Pattern.quote(name) + "\\b.*\\)\"\\s*"
                        + "(?:;\\s*then\\s*|(?:\\|\\||&&)\\s*.*)?$", Pattern.DOTALL)
                .matcher(text).matches();
    }
}
