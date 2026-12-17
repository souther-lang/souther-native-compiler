package souther.nativecode;

import org.junit.jupiter.api.Test;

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
 * made. So each step of each such function but its last is one that cannot fail, a condition, or a
 * command whose failure is read where it is ({@code || ...}); and where it fails, the function says
 * so and ends, whatever it was run in. A command this cannot see into, an expansion such as
 * {@code "$@"}, is never followed by {@code || ...}, which would stop set -e in it where it is a
 * function: it is run last, under set -e, where nothing but a trap reads how it ends. That a function
 * run so does stop where a step fails is held by running one (verify-rust-runtime-release.sh).
 */
class NoFunctionReliesOnSetETest {

    /** The scripts these are, and what they source: what publishes, builds, and the verifications' commits. */
    private static final Pattern HELD = Pattern.compile(
            "asking\\.sh|[a-z]+-runtime\\.sh|git-alone\\.sh|verifying\\.sh|publish-[a-z-]+\\.sh|central-publication\\.sh"
                    + "|[a-z]+-cart-example\\.sh");

    /** Words a step begins with that cannot fail, or that a step's failure is read by. */
    private static final Set<String> CANNOT_FAIL = Set.of(
            "local", "return", "exit", ":", "shift", "export", "unset", "set", "trap", "case", "esac", ";;",
            "if", "then", "elif", "else", "fi", "for", "while", "until", "do", "done", "(", ")", "{", "}",
            "break", "continue", "exec");

    private static final Pattern ASSIGNS = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*(?:\\[[^]]*])?=.*$");

    private static final Pattern ARM = Pattern.compile("^(?:[^\\s(]|'[^']*'|\"[^\"]*\")[^\\s]*?(?:\\s*\\|\\s*\\S+)*\\)\\s*(.*)$");

    private static final Pattern TO_A_FILE = Pattern.compile("(?<![0-9&])>>?\\s*(?!&)\\S");

    @Test
    void everyStepOfAFunctionButItsLastIsOneWhoseFailureIsRead() {
        List<String> unread = Scripts.commands().stream()
                .filter(it -> HELD.matcher(it.script().getFileName().toString()).matches())
                .filter(it -> !it.function().isEmpty())
                .filter(it -> it.last() ? unseenAndRead(it.code().strip()) : !read(it.code().strip()))
                .map(Scripts.Command::where)
                .toList();
        assertThat(unread).as("steps of a function whose failure set -e would be left to stop").isEmpty();
    }

    /** A command whose name is an expansion, which may be a function that relies on set -e. */
    private static final Pattern UNSEEN = Pattern.compile("^\"?\\$[{@0-9A-Za-z_]");

    /** An expansion whose ending is read, last or not: that stops set -e in it where it is a function. */
    private static boolean unseenAndRead(String step) {
        return UNSEEN.matcher(step).find() && (step.contains("||") || step.contains("&&"));
    }

    private static boolean read(String step) {
        if (UNSEEN.matcher(step).find()) {
            // `"$@" || exit` reads how the command ended, and where it is a function, that is what
            // stops set -e in it: an expansion is run last under set -e, or it is not read at all.
            return false;
        }
        if (step.contains("||")) {
            return true;
        }
        java.util.regex.Matcher arm = ARM.matcher(step);
        if (step.endsWith(";;") && arm.matches()) {
            step = arm.group(1).replaceFirst("\\s*;;$", "").strip();
            if (step.isEmpty()) {
                return true;
            }
        } else if (step.endsWith(")") && !step.contains(" ") || step.matches("^[^ ]+(\\s*\\|\\s*[^ ]+)*\\)$")) {
            return true;
        }
        String first = step.split("\\s+", 2)[0];
        if (CANNOT_FAIL.contains(first)) {
            return true;
        }
        if ((first.equals("echo") || first.equals("printf")) && !step.contains("|")
                && (step.endsWith(">&2") || !TO_A_FILE.matcher(step).find())) {
            return true;
        }
        return !step.contains("$(") && !step.contains("|") && !step.contains("&&") && !step.contains("<")
                && !TO_A_FILE.matcher(step).find() && ASSIGNS.matcher(step).matches();
    }
}
