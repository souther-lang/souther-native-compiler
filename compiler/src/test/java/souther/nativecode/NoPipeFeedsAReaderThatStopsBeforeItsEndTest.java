package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * <p>So a pipe, {@code |} or {@code |&}, of each script and each step's {@code run} that bash runs,
 * as {@link Scripts} reads them, feeds only a command known to read its input to the end, by the name
 * it runs ({@link Scripts.Part#command}): {@link #READS_WHOLE}, {@code grep} asked for no more than
 * whether or so many, a {@code sed} that does not quit, an {@code awk} that does not exit, a
 * {@code curl} that reads its options from it, a {@code while} loop that does not leave before its
 * input does, and a function whose body reads it with one of those. What it does not know is refused, however it is written, so a new way to write a reader
 * that stops is not let through for not being listed: it is written the known way, or added to what
 * is known with why. What such a reader would read is otherwise given it whole, as a here-string or a
 * file, or what it answers is asked of the shell itself: {@code [[ ]]} for whether a text holds
 * another, {@code ${text%%$'\n'*}} for a first line.
 */
class NoPipeFeedsAReaderThatStopsBeforeItsEndTest {

    /** What reads its input to the end whatever it is given, by its name. */
    private static final Set<String> READS_WHOLE = Set.of("base64", "cat", "cksum", "cut", "diff", "gzip", "jq",
            "md5sum", "od", "sha1sum", "sha256sum", "sha512sum", "shasum", "sort", "tail", "tar", "tee", "tr", "uniq",
            "wc", "xz", "zstd");

    /** A grep that stops at the first line it matches, or at so many, or once it knows a file matches. */
    private static final Pattern GREP_STOPS = Pattern.compile("\\s-(?:-(?:quiet|silent|max-count|files-with)|[A-Za-z]*[qmlL])");

    /** A sed script with a command that quits: {@code q} or {@code Q} where a command starts and ends. */
    private static final Pattern SED_QUITS = Pattern.compile("(?:^|[;{'\"\\s\\d/])[qQ](?=\\s*(?:[;}'\"\\d]|$))");

    private static final Pattern AWK_EXITS = Pattern.compile("\\bexit\\b");

    /** An awk program's {@code END} action, which runs once all its input is read; an exit there leaves nothing unread. */
    private static final Pattern AWK_AT_THE_END = Pattern.compile("\\bEND\\s*\\{[^{}]*}");

    /**
     * A curl told to read its options from its input, which it reads to the end where it reads its
     * options, before it sends anything.
     */
    private static final Pattern CURL_CONFIGURED = Pattern.compile("\\s(?:-K|--config)\\s+-(?:\\s|$)");

    private static final Set<String> LEAVES = Set.of("break", "exit", "return");

    @Test
    void nothingIsPipedButIntoAReaderKnownToReadToItsEnd() {
        List<Scripts.Command> commands = Scripts.commands();
        Map<String, List<Scripts.Part>> functions = functions(commands);
        Map<String, List<Scripts.Part>> scripts = new LinkedHashMap<>();
        for (Scripts.Command command : commands) {
            scripts.computeIfAbsent(Scripts.said(command.script()), it -> new ArrayList<>()).addAll(command.parts());
        }
        List<String> stopping = new ArrayList<>();
        scripts.forEach((script, parts) -> stopping.addAll(stops(script, parts, functions)));
        stopping.addAll(stepsThatStop(Workflow.everyOne(), functions));
        assertThat(stopping).as("pipes into a reader not known to read all that is written to it").isEmpty();
    }

    /**
     * A function the scripts define is read through: its input is the input of the first part of its
     * body, so it reads to the end where that does, and where every function of its name does.
     */
    @Test
    void aPipeIntoAFunctionIsAskedOfWhatItsBodyReadsWith() {
        List<Scripts.Command> commands = Scripts.commands(Path.of("a.sh"), List.of(
                "whole() {",
                "    grep -E 'v[0-9]+' || true",
                "}",
                "first() {",
                "    head -n 1",
                "}",
                "find . | whole",
                "find . | first"));
        Map<String, List<Scripts.Part>> functions = functions(commands);
        assertThat(commands.stream().map(it -> stops(it.where(), it.parts(), functions).isEmpty()).toList())
                .containsExactly(true, true, true, false);
    }

    /** Of each function the scripts define, by its name, the first part of each body of that name. */
    private static Map<String, List<Scripts.Part>> functions(List<Scripts.Command> commands) {
        Map<String, List<Scripts.Part>> functions = new LinkedHashMap<>();
        Set<String> begun = new HashSet<>();
        for (Scripts.Command command : commands) {
            String function = command.function();
            if (!function.isEmpty() && begun.add(Scripts.said(command.script()) + " " + function)
                    && !command.parts().isEmpty()) {
                functions.computeIfAbsent(function, it -> new ArrayList<>()).add(command.parts().getFirst());
            }
        }
        return functions;
    }

    /**
     * Each step is read apart, however it is called: two of one name that both pipe into a reader
     * that stops are two, and two of one name that do not are none, whatever their text joined would
     * be. A run pwsh runs is not read; one on the runners a matrix names is read as theirs.
     */
    @Test
    void aStepIsReadApartFromAnotherOfItsNameAndByItsShell() {
        Workflow workflow = Workflow.of("a.yml", """
                jobs:
                  j:
                    runs-on: ubuntu-latest
                    steps:
                      - name: List
                        run: find "$repository" | command head -n 1
                      - name: List
                        run: git ls-remote o | read first
                      - name: Inspect
                        run: "echo done # |"
                      - name: Inspect
                        run: head -n 1 input.txt
                  windows:
                    runs-on: windows-latest
                    steps:
                      - run: Get-ChildItem | Select-Object -First 1
                  hosts:
                    strategy:
                      matrix:
                        on: [ubuntu-latest]
                        include:
                          - { platform: macos, on: macos-latest }
                    runs-on: ${{ matrix.on }}
                    steps:
                      - run: echo done
                """);
        assertThat(stepsThatStop(List.of(workflow), Map.of())).containsExactly("a.yml j steps[0]: List", "a.yml j steps[1]: List");
    }

    /** A step whose shell the text does not tell is refused, and not read as bash's or as none's. */
    @Test
    void aStepWhoseShellIsNotToldIsRefused() {
        for (String runner : List.of("[ubuntu-latest, windows-latest]", "${{ inputs.runner }}")) {
            Workflow workflow = Workflow.of("a.yml", """
                    jobs:
                      j:
                        strategy:
                          matrix:
                            on: %s
                        runs-on: ${{ matrix.on }}
                        steps:
                          - run: echo done
                    """.formatted(runner));
            assertThatThrownBy(() -> stepsThatStop(List.of(workflow), Map.of())).hasMessageContaining("a.yml j steps[0]");
        }
    }

    /** What is to be found, in each way it is written, and what is not known to read to the end. */
    @ParameterizedTest
    @ValueSource(strings = {
        "printf '%s\\n' \"$records\" | head -n 20 >&2",
        "if ! printf '%s' \"$v\" | grep -Eq '^[0-9]+$'; then\n  :\nfi",
        "find . | sed -n '/x/{p;q;}'",
        "find . | sed 5q",
        "git ls-remote o | read first",
        "find \"$repository\" | \\\n    command head -n 1",
        "find \"$repository\" | /usr/bin/head -n 1",
        "find . | LC_ALL=C command head -n 1",
        "seq 100000 |& head -n 1",
        "x=\"$(find . | head -n 1)\"",
        "find . | awk 'NR == 1 { print; exit }'",
        "find . | xargs echo",
        "printf '%s' \"$data\" | curl -T - \"$url\"",
        "find . | while read -r f; do\n  break\ndone"
    })
    void aPipeIntoAReaderNotKnownToReadToItsEndIsFound(String command) {
        assertThat(stops(command)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "head -n 20 <<< \"$records\" >&2",
        "grep -qx parent <<< \"$artifacts\" || stop",
        "printf '%s\\n' \"$said\" | cut -f 1 || stop_because x",
        "printf '%s\\n' \"$x\" | while IFS= read -r line; do :; done",
        "a || head -1 f",
        "find . | sed -n 's/q/x/p'",
        "find . | LC_ALL=C sort",
        "find . | grep -v x",
        "printf '%s\\n' \"$s\" | awk 'NF != 2 { bad = 1 } END { exit bad }'",
        "printf 'header = \"%s\"\\n' \"$h\" | curl -q -K - \"$@\""
    })
    void whatReadsToTheEndIsNotFound(String command) {
        assertThat(stops(command)).isFalse();
    }

    private static boolean stops(String lines) {
        List<Scripts.Part> parts = Scripts.commands(Path.of("a.sh"), List.of(lines.split("\n"))).stream()
                .flatMap(it -> it.parts().stream()).toList();
        return !stops("a.sh", parts, Map.of()).isEmpty();
    }

    /**
     * The steps of <workflows>, each read apart, whose run pipes into a reader not known to read to
     * the end, where <functions> are the scripts' functions, which a run that sources one may call.
     */
    private static List<String> stepsThatStop(List<Workflow> workflows, Map<String, List<Scripts.Part>> functions) {
        List<String> stopping = new ArrayList<>();
        for (Scripts.Run run : Scripts.runs(workflows)) {
            if (!stops(run.step().where(), run.parts(), functions).isEmpty()) {
                stopping.add(run.step().where());
            }
        }
        return stopping;
    }

    /**
     * Where, of <parts>, a list of the shell of <where> in the order the shell reads it, and of the
     * groups they hold, a pipe feeds a reader not known to read to its end; a while loop it feeds is
     * asked at its {@code done} whether it may leave first.
     */
    private static List<String> stops(String where, List<Scripts.Part> parts, Map<String, List<Scripts.Part>> functions) {
        List<String> stopping = new ArrayList<>();
        int loops = 0;
        boolean fed = false;
        boolean leaves = false;
        for (int at = 0; at < parts.size(); at++) {
            Scripts.Part part = parts.get(at);
            String command = part.command();
            boolean piped = at > 0 && parts.get(at - 1).pipes();
            if (piped && !readsWhole(part, functions, new HashSet<>())) {
                stopping.add(where + ": a pipe into " + part.own().lines().findFirst().orElse("").strip());
            }
            if (!part.loop().isEmpty()) {
                if (loops == 0) {
                    fed = piped;
                    leaves = false;
                }
                loops++;
            } else if (command.equals("done") && loops > 0) {
                loops--;
                if (loops == 0 && fed && leaves) {
                    stopping.add(where + ": a pipe into a while loop that may leave before its input does");
                }
            } else if (loops > 0 && LEAVES.contains(command)) {
                leaves = true;
            }
            for (Scripts.Group group : part.groups()) {
                stopping.addAll(stops(where, group.parts(), functions));
            }
        }
        return stopping;
    }

    /**
     * Whether <part> reads what a pipe gives it to the end; a {@code while} is asked of its body at
     * its end, and a function of <functions> of the first part of each body of its name, but one of
     * <asked>, which a function that calls itself would ask again.
     */
    private static boolean readsWhole(Scripts.Part part, Map<String, List<Scripts.Part>> functions, Set<String> asked) {
        if (part.loop().equals("while")) {
            return true;
        }
        String command = part.command();
        return switch (command) {
            case "grep" -> !GREP_STOPS.matcher(part.own()).find();
            case "sed" -> !SED_QUITS.matcher(part.own()).find();
            case "awk" -> !AWK_EXITS.matcher(AWK_AT_THE_END.matcher(part.own()).replaceAll("")).find();
            case "curl" -> CURL_CONFIGURED.matcher(part.own()).find();
            default -> READS_WHOLE.contains(command) || (functions.containsKey(command) && asked.add(command)
                    && functions.get(command).stream().allMatch(it -> readsWhole(it, functions, asked)));
        };
    }
}
