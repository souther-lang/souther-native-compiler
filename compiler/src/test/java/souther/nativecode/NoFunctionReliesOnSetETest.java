package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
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
 * A function of what publishes or builds does not rely on set -e to stop where a step fails. Bash
 * keeps set -e in force only where nothing reads how a command ends: in a command substitution, in
 * the condition of an {@code if} or a {@code while}, on the left of {@code &&} or {@code ||}, and in
 * every function and subshell run there, it ends nothing. These functions are run there ({@code
 * x="$(runtime_commit ...)"}, {@code if registry_lists ...}), so a step that failed in one went on to
 * the next: a commit made of an index that was not read, a check that took a fixture that was not
 * made. So each step of each such function but its last, each list the shell runs as one, is the
 * condition of an {@code if} or a loop, one command that cannot fail, or a list whose failure is read
 * where it is: by an or, after which comes one command that cannot fail or a call of a function that
 * ends the script. What a part is asked of is the part: a list whose first command cannot fail is not
 * a list that cannot. A word that opens or goes on with a compound command, {@code then} or
 * {@code do}, is no command, and what follows it is asked of.
 *
 * <p>A function ends the script where each of its definitions runs one command after another, with
 * no condition, loop or return and none apart, and last {@code exit} with a status that is not 0:
 * an {@code exit} that a condition may skip ends nothing, one run apart by {@code &} ends only the
 * shell it is run in, and a bare one ends the script with the status of the command before it, which
 * a message has. A list run apart is read by nothing, whatever follows its or.
 *
 * <p>A command this cannot see into, an expansion such as {@code "$@"}, is never followed by an
 * operator, which would stop set -e in it where it is a function: it is run last, under set -e, where
 * nothing but a trap reads how it ends. That a function run so does stop where a step fails is held
 * by running one (verify-rust-runtime-release.sh).
 */
class NoFunctionReliesOnSetETest {

    /** The scripts these are, and what they source: what publishes, builds, and the verifications' commits. */
    private static final List<String> HELD_SCRIPTS = List.of("asking\\.sh", "[a-z]+-runtime\\.sh",
            "git-alone\\.sh", "verifying\\.sh", "publish-[a-z-]+\\.sh", "central-publication\\.sh",
            "[a-z]+-cart-example\\.sh");

    private static final Pattern HELD = Scripts.ofScripts(HELD_SCRIPTS);

    @Test
    void everyScriptHeldIsOneThereIs() {
        assertThat(Scripts.namingNone(HELD_SCRIPTS)).as("names held that take no script").isEmpty();
    }

    /** Words that make the list after them a condition, whose ending they read. */
    private static final Set<String> CONDITIONS = Set.of("if", "elif", "while", "until");

    /** Words a command may follow in its part, which open or go on with a compound command. */
    private static final Pattern GOES_ON = Pattern.compile("^(?:then|do|else|\\{)(?:\\s+|$)");

    /** Commands that cannot fail, and the words that close a compound command, alone. */
    private static final Set<String> CANNOT_FAIL = Set.of(
            "local", "return", "exit", ":", "true", "shift", "export", "unset", "set", "trap", "case", "for",
            "break", "continue", "exec", "fi", "done", "esac", "}");

    /** What a function that ends the script runs: no word of control flow but its last exit. */
    private static final Set<String> CONTROL = Set.of(
            "if", "elif", "else", "then", "fi", "case", "esac", "for", "while", "until", "do", "done",
            "return", "exit", "break", "continue", "{", "}", "!");

    private static final Pattern EXITS = Pattern.compile("exit\\s+0*[1-9][0-9]*");

    private static final Pattern ASSIGNS = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*(?:\\[[^]]*])?=.*$");

    private static final Pattern TO_A_FILE = Pattern.compile("(?<![0-9&])>>?\\s*(?!&)\\S");

    /** A command whose name is an expansion, which may be a function that relies on set -e. */
    private static final Pattern UNSEEN = Pattern.compile("^\"?\\$[{@0-9A-Za-z_]");

    @Test
    void everyStepOfAFunctionButItsLastIsOneWhoseFailureIsRead() {
        List<Scripts.Command> commands = Scripts.commands();
        assertThat(unread(commands.stream().filter(it -> HELD.matcher(Repository.nameOf(it.script())).matches())
                .toList(), stopping(commands)))
                .as("steps of a function whose failure set -e would be left to stop").isEmpty();
    }

    /**
     * A list's failure is read by an or followed by what cannot fail or ends the script, and not by
     * its first command's not failing, nor by a function that ends with an exit a condition may skip,
     * one with no status or one run apart, nor where the list itself is run apart.
     */
    @Test
    void aStepIsAskedOfAsTheListItIs() {
        List<Scripts.Command> commands = Scripts.commands(Path.of("a.sh"), List.of(
                "stop() {",
                "    echo \"$*\" >&2",
                "    exit 1",
                "}",
                "maybe() {",
                "    should && exit 1",
                "}",
                "bare() {",
                "    echo \"$*\" >&2",
                "    exit",
                "}",
                "away() {",
                "    echo \"$*\" >&2",
                "    exit 1 &",
                "}",
                "f() {",
                "    true",
                "    true && prepare",
                "    prepare || recover",
                "    prepare || return 1",
                "    true && prepare || return 1",
                "    prepare || stop",
                "    prepare || maybe",
                "    prepare || bare",
                "    prepare || away",
                "    prepare || stop &",
                "    if a; then prepare; fi",
                "    last",
                "}"));
        assertThat(unread(commands, stopping(commands))).containsExactly(
                "a.sh:18: true && prepare",
                "a.sh:19: prepare || recover",
                "a.sh:23: prepare || maybe",
                "a.sh:24: prepare || bare",
                "a.sh:25: prepare || away",
                "a.sh:26: prepare || stop &",
                "a.sh:27: if a; then prepare; fi");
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
                    break;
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
            if (!part.joins()) {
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
     * The functions that end the script, by name: each definition of the name runs its commands one
     * after another and last exits with a status that is not 0, so that a name two scripts define is
     * one only where both end it.
     */
    private static Set<String> stopping(List<Scripts.Command> commands) {
        Map<String, List<List<Scripts.Part>>> defining = new HashMap<>();
        Set<String> ending = new HashSet<>();
        Set<String> not = new HashSet<>();
        for (Scripts.Command command : commands) {
            if (command.function().isEmpty()) {
                continue;
            }
            String definition = command.script() + " " + command.function();
            List<List<Scripts.Part>> steps = defining.computeIfAbsent(definition, it -> new ArrayList<>());
            steps.addAll(steps(command.parts()));
            if (command.last()) {
                (ends(steps) ? ending : not).add(command.function());
                defining.remove(definition);
            }
        }
        ending.removeAll(not);
        return ending;
    }

    /** Whether <steps>, a definition's, are one command each, none of control flow, and last an exit that is not 0. */
    private static boolean ends(List<List<Scripts.Part>> steps) {
        if (steps.isEmpty()) {
            return false;
        }
        for (int at = 0; at < steps.size(); at++) {
            List<Scripts.Part> step = steps.get(at);
            if (step.size() != 1 || step.get(0).background()) {
                return false;
            }
            String own = step.get(0).own();
            if (at == steps.size() - 1) {
                return EXITS.matcher(own).matches();
            }
            if (CONTROL.contains(own.split("\\s+", 2)[0])) {
                return false;
            }
        }
        return false;
    }

    /** An expansion whose ending is read, last or not: that stops set -e in it where it is a function. */
    private static boolean unseenAndRead(List<Scripts.Part> step) {
        for (int at = 0; at < step.size() - 1; at++) {
            if (UNSEEN.matcher(command(step.get(at))).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean read(List<Scripts.Part> step, Set<String> stopping) {
        if (step.get(step.size() - 1).background()) {
            // Run apart, its ending is read by nothing, and an exit in it ends only itself.
            return false;
        }
        for (Scripts.Part part : step) {
            if (UNSEEN.matcher(command(part)).find()) {
                // `"$@" || exit` reads how the command ended, and where it is a function, that is what
                // stops set -e in it: an expansion is run last under set -e, or it is not read at all.
                return false;
            }
        }
        if (CONDITIONS.contains(first(command(step.get(0))))) {
            return true;
        }
        int or = -1;
        for (int at = 0; at < step.size() - 1; at++) {
            if (step.get(at).operator().equals("||")) {
                or = at;
            }
        }
        if (or >= 0) {
            Scripts.Part after = step.get(or + 1);
            return or == step.size() - 2 && (stopping.contains(first(command(after))) || cannotFail(after));
        }
        return step.size() == 1 && cannotFail(step.get(0));
    }

    /** Whether <part>, run alone, cannot fail. */
    private static boolean cannotFail(Scripts.Part part) {
        String command = command(part);
        String first = first(command);
        if (command.isEmpty() || CANNOT_FAIL.contains(first)) {
            return true;
        }
        if ((first.equals("echo") || first.equals("printf"))
                && (command.endsWith(">&2") || !TO_A_FILE.matcher(command).find())) {
            return true;
        }
        return part.groups().isEmpty() && !command.contains("<") && !TO_A_FILE.matcher(command).find()
                && ASSIGNS.matcher(command).matches();
    }

    /** What <part> runs: its own words after any that open or go on with a compound command. */
    private static String command(Scripts.Part part) {
        String own = part.own();
        Matcher goes = GOES_ON.matcher(own);
        while (goes.find()) {
            own = own.substring(goes.end());
            goes = GOES_ON.matcher(own);
        }
        return own;
    }

    private static String first(String command) {
        return command.split("\\s+", 2)[0];
    }
}
