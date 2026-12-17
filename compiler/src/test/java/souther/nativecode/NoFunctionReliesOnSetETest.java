package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A function of what publishes or builds does not rely on set -e to stop where a step fails. Bash
 * keeps set -e in force only where nothing reads how a command ends: in a command substitution, in
 * the condition of an {@code if} or a {@code while}, on the left of {@code &&} or {@code ||}, and in
 * every function and subshell run there, it ends nothing. These functions are run there ({@code
 * x="$(runtime_commit ...)"}, {@code if registry_lists ...}), so a step that failed in one went on to
 * the next: a commit made of an index that was not read, a check that took a fixture that was not
 * made. So each step of each such function but its last, each list the shell runs as one, is one
 * that cannot fail, a condition, or one whose failure is read where it is: by an or, after which
 * comes what cannot fail or a function that ends the script, as each of its definitions does last.
 * After an or, what can fail fails unread as the step would have. Where a step fails, so, the
 * function says so and ends, whatever it was run in. A command this cannot see into, an expansion
 * such as {@code "$@"}, is never followed by {@code || ...}, which would stop set -e in it where it is
 * a function: it is run last, under set -e, where nothing but a trap reads how it ends. That a
 * function run so does stop where a step fails is held by running one
 * (verify-rust-runtime-release.sh).
 */
class NoFunctionReliesOnSetETest {

    /** The scripts these are, and what they source: what publishes, builds, and the verifications' commits. */
    private static final Pattern HELD = Pattern.compile(
            "asking\\.sh|[a-z]+-runtime\\.sh|git-alone\\.sh|verifying\\.sh|publish-[a-z-]+\\.sh|central-publication\\.sh"
                    + "|[a-z]+-cart-example\\.sh");

    /** Words a step begins with that cannot fail, or that a step's failure is read by. */
    private static final Set<String> CANNOT_FAIL = Set.of(
            "local", "return", "exit", ":", "true", "shift", "export", "unset", "set", "trap", "case", "esac",
            "if", "then", "elif", "else", "fi", "for", "while", "until", "do", "done", "{", "}",
            "break", "continue", "exec");

    private static final Pattern ASSIGNS = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*(?:\\[[^]]*])?=.*$");

    private static final Pattern TO_A_FILE = Pattern.compile("(?<![0-9&])>>?\\s*(?!&)\\S");

    /** A command whose name is an expansion, which may be a function that relies on set -e. */
    private static final Pattern UNSEEN = Pattern.compile("^\"?\\$[{@0-9A-Za-z_]");

    /** The operators that end a list the shell runs as one step. */
    private static final Set<String> ENDS_A_STEP = Set.of(";", ";;", "&");

    @Test
    void everyStepOfAFunctionButItsLastIsOneWhoseFailureIsRead() {
        List<Scripts.Command> commands = Scripts.commands();
        assertThat(unread(commands.stream().filter(it -> HELD.matcher(it.script().getFileName().toString()).matches())
                .toList(), stopping(commands)))
                .as("steps of a function whose failure set -e would be left to stop").isEmpty();
    }

    /** What follows an or reads the failure before it where it stops the script or cannot fail itself. */
    @Test
    void anOrReadsAFailureWhereWhatFollowsItCannotFailOrEndsTheScript() {
        List<Scripts.Command> commands = Scripts.commands(Path.of("a.sh"), List.of(
                "stop() {",
                "    exit 1",
                "}",
                "f() {",
                "    prepare || recover",
                "    prepare || stop; echo published",
                "    prepare || return 1",
                "    last",
                "}"));
        assertThat(unread(commands, stopping(commands))).containsExactly("a.sh:5: prepare || recover");
    }

    /** The steps of the functions of <commands> but each one's last whose failure is not read. */
    private static List<String> unread(List<Scripts.Command> commands, Set<String> stopping) {
        List<String> unread = new ArrayList<>();
        for (Scripts.Command command : commands) {
            if (command.function().isEmpty()) {
                continue;
            }
            List<List<Scripts.Part>> steps = steps(command.parts());
            for (int at = 0; at < steps.size(); at++) {
                List<Scripts.Part> step = steps.get(at);
                boolean last = command.last() && at == steps.size() - 1;
                if (last ? unseenAndRead(step) : !read(step, stopping)) {
                    unread.add(command.where());
                }
            }
        }
        return unread;
    }

    /** The lists of <parts> the shell runs one after another, each a step. */
    private static List<List<Scripts.Part>> steps(List<Scripts.Part> parts) {
        List<List<Scripts.Part>> steps = new ArrayList<>();
        List<Scripts.Part> step = new ArrayList<>();
        for (Scripts.Part part : parts) {
            step.add(part);
            if (ENDS_A_STEP.contains(part.operator())) {
                steps.add(step);
                step = new ArrayList<>();
            }
        }
        if (!step.isEmpty()) {
            steps.add(step);
        }
        return steps;
    }

    /**
     * The functions that end the script, by name: each definition of the name has exit for its last
     * command, so that a name two scripts define alike is one only where both end it.
     */
    private static Set<String> stopping(List<Scripts.Command> commands) {
        Set<String> ending = new HashSet<>();
        Set<String> not = new HashSet<>();
        for (Scripts.Command command : commands) {
            if (command.last() && !command.parts().isEmpty()) {
                (first(command.parts().get(command.parts().size() - 1)).equals("exit") ? ending : not)
                        .add(command.function());
            }
        }
        ending.removeAll(not);
        return ending;
    }

    /** An expansion whose ending is read, last or not: that stops set -e in it where it is a function. */
    private static boolean unseenAndRead(List<Scripts.Part> step) {
        return UNSEEN.matcher(step.get(0).code()).find() && step.size() > 1;
    }

    private static boolean read(List<Scripts.Part> step, Set<String> stopping) {
        if (UNSEEN.matcher(step.get(0).code()).find()) {
            // `"$@" || exit` reads how the command ended, and where it is a function, that is what
            // stops set -e in it: an expansion is run last under set -e, or it is not read at all.
            return false;
        }
        String first = first(step.get(0));
        if (CANNOT_FAIL.contains(first)) {
            return true;
        }
        int or = -1;
        for (int at = 0; at < step.size() - 1; at++) {
            if (step.get(at).operator().equals("||")) {
                or = at;
            }
        }
        if (or >= 0) {
            return or == step.size() - 2 && (stopping.contains(first(step.get(or + 1))) || alone(step.get(or + 1)));
        }
        return step.size() == 1 && alone(step.get(0));
    }

    /** Whether <part>, run alone, cannot fail. */
    private static boolean alone(Scripts.Part part) {
        String own = part.own();
        String first = first(part);
        if (CANNOT_FAIL.contains(first)) {
            return true;
        }
        if ((first.equals("echo") || first.equals("printf"))
                && (own.endsWith(">&2") || !TO_A_FILE.matcher(own).find())) {
            return true;
        }
        return part.groups().isEmpty() && !own.contains("<") && !TO_A_FILE.matcher(own).find()
                && ASSIGNS.matcher(own).matches();
    }

    private static String first(Scripts.Part part) {
        return part.own().split("\\s+", 2)[0];
    }
}
