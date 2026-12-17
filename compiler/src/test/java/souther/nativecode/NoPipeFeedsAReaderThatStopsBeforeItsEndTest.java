package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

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
 * <p>So what such a reader reads is given it whole, as a here-string or a file, or what it answers
 * is asked of the shell itself: {@code [[ ]]} for whether a text holds another,
 * {@code ${text%%$'\n'*}} for a first line. What is asked here is each pipe, {@code |} or
 * {@code |&}, of each script and each step's {@code run} that bash runs, as {@link Scripts} reads
 * them, and whether the part it pipes into is such a reader, by a pattern of the ways this
 * repository writes one.
 *
 * <p>That is a lint: it finds the forms known here, and promises nothing of any other way to write
 * a reader that stops. What the shell does is held by running it, and by shellcheck in CI. Which
 * shell runs a step's run is read from the workflows, and that is whole: a step whose shell the text
 * does not tell, on runners of two kinds or named by an expression a matrix does not answer, is
 * refused.
 */
class NoPipeFeedsAReaderThatStopsBeforeItsEndTest {

    /**
     * A reader that stops before the end, after {@code command} or not: head, read, grep asked
     * whether, for so many, or for the files that hold, and sed told to quit.
     */
    private static final Pattern A_READER_THAT_STOPS = Pattern.compile(
            "(?:command\\s+)?(?:head\\b|read\\b"
                    + "|grep\\b[^|]*\\s-(?:-quiet|-silent|-max-count|-files-with|[A-Za-z]*[qlmL])"
                    + "|sed\\b[^|]*[;{'0-9]\\s*q\\s*[;}'])");

    @Test
    void noScriptPipesIntoAReaderThatStopsBeforeItsEnd() {
        List<String> stopping = new ArrayList<>();
        for (Scripts.Command command : Scripts.commands()) {
            if (stops(command.parts())) {
                stopping.add(command.where());
            }
        }
        stopping.addAll(stepsThatStop(Workflow.everyOne()));
        assertThat(stopping).as("pipes into a reader that may stop before what writes them has written all").isEmpty();
    }

    @Test
    void everyStepSaysTheShellItRunsWithWhereItsRunnersDoNot() {
        assertThat(untold(Workflow.everyOne()))
                .as("steps whose shell the text does not tell, on runners an expression names: say shell:").isEmpty();
    }

    /**
     * Each step is read apart, however it is called, and by the shell that runs it: two of one name
     * that both pipe into a reader that stops are two, a run pwsh runs is not bash's, a matrix's
     * runners are read from the matrix, and a step whose shell the text does not tell is told apart.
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
                      - run: Get-ChildItem | Select-Object -First 1 | head
                  linux:
                    strategy:
                      matrix:
                        os: [ubuntu-latest, macos-latest]
                    runs-on: ${{ matrix.os }}
                    steps:
                      - run: find . | head -n 1
                  mixed:
                    strategy:
                      matrix:
                        os: [ubuntu-latest, windows-latest]
                    runs-on: ${{ matrix.os }}
                    steps:
                      - run: echo done
                      - shell: bash
                        run: echo done
                  unnamed:
                    runs-on: ${{ inputs.runner }}
                    steps:
                      - run: echo done
                """);
        assertThat(List.of(stepsThatStop(List.of(workflow)), untold(List.of(workflow)))).containsExactly(
                List.of("a.yml j steps[0]: List", "a.yml j steps[1]: List", "a.yml linux steps[0]: find . | head -n 1"),
                List.of("a.yml mixed steps[0]: echo done", "a.yml unnamed steps[0]: echo done"));
    }

    /** The steps of <workflows>, each read apart, whose run bash runs and pipes into a reader that stops. */
    private static List<String> stepsThatStop(List<Workflow> workflows) {
        List<String> stopping = new ArrayList<>();
        for (Workflow workflow : workflows) {
            for (Workflow.Step step : workflow.steps()) {
                if (step.runByBash() && Scripts.commands(Path.of(workflow.name()), step.run().lines().toList()).stream()
                        .anyMatch(it -> stops(it.parts()))) {
                    stopping.add(step.where());
                }
            }
        }
        return stopping;
    }

    /** The steps of <workflows> with a run whose shell the text does not tell. */
    private static List<String> untold(List<Workflow> workflows) {
        return workflows.stream().flatMap(it -> it.steps().stream())
                .filter(step -> !step.run().isEmpty() && step.shell().isEmpty()).map(Workflow.Step::where).toList();
    }

    /** What is to be found, in the ways the scripts write it, and the forms that read to the end. */
    @ParameterizedTest
    @ValueSource(strings = {
        "printf '%s\\n' \"$records\" | head -n 20 >&2",
        "if ! printf '%s' \"$v\" | grep -Eq '^[0-9]+$'; then",
        "find . | sed -n '/x/{p;q;}'",
        "git ls-remote o | read first",
        "find \"$repository\" | \\\n    command head -n 1",
        "seq 100000 |& head -n 1",
        "x=\"$(find . | head -n 1)\""
    })
    void aPipeIntoAReaderThatStopsIsFound(String command) {
        assertThat(stops(command)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "head -n 20 <<< \"$records\" >&2",
        "grep -qx parent <<< \"$artifacts\" || stop",
        "printf '%s\\n' \"$said\" | cut -f 1 || stop_because x",
        "printf '%s\\n' \"$x\" | while IFS= read -r line; do :; done",
        "a || head -1 f",
        "find . | sed -n 's/q/x/p'"
    })
    void whatReadsToTheEndIsNotFound(String command) {
        assertThat(stops(command)).isFalse();
    }

    private static boolean stops(String lines) {
        return Scripts.commands(Path.of("a.sh"), List.of(lines.split("\n"))).stream().anyMatch(it -> stops(it.parts()));
    }

    /** Whether a part of <parts>, or of a group one of them holds, pipes into a reader that stops. */
    private static boolean stops(List<Scripts.Part> parts) {
        for (int at = 0; at < parts.size(); at++) {
            Scripts.Part part = parts.get(at);
            if (part.pipes() && at + 1 < parts.size()
                    && A_READER_THAT_STOPS.matcher(parts.get(at + 1).own()).lookingAt()) {
                return true;
            }
            if (part.groups().stream().anyMatch(group -> stops(group.parts()))) {
                return true;
            }
        }
        return false;
    }
}
