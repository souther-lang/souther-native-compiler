package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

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
 * shell runs a step's run is read from the workflows, and that is whole over what it knows: the
 * shells GitHub names and the runners it hosts, by their labels. A step whose shell is anything else
 * is refused until it says one: on runners of two kinds, on a runner GitHub does not host, named by
 * an expression a matrix does not answer, or by a shell named otherwise than GitHub names its own.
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
                .as("steps whose shell the text does not tell: say shell: bash, sh, pwsh, powershell, cmd or python")
                .isEmpty();
    }

    /**
     * Each step is read apart, however it is called, and by the shell that runs it: two of one name
     * that both pipe into a reader that stops are two, a run pwsh runs is not bash's, a matrix's
     * runners are read from the matrix, a job's default is the shell of its steps, and a step whose
     * shell the text does not tell, on a runner GitHub does not host or by a shell named otherwise
     * than GitHub names its own, is told apart.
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
                      - shell:
                        run: echo done
                      - run: |
                          # the first command names the step
                          find . | head -n 1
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
                  hosted:
                    runs-on: self-hosted
                    steps:
                      - run: echo done
                      - shell: ${{ inputs.shell }}
                        run: echo done
                      - shell: bash -e {0}
                        run: echo done
                      - shell: bash
                        run: echo done
                  computed:
                    strategy:
                      matrix: ${{ fromJSON(inputs.matrix) }}
                    runs-on: ${{ matrix.os }}
                    steps:
                      - run: echo done
                  included:
                    strategy:
                      matrix:
                        os: [ubuntu-latest]
                        include: ${{ fromJSON(inputs.extra) }}
                    runs-on: ${{ matrix.os }}
                    steps:
                      - run: echo done
                  defaulted:
                    runs-on: self-hosted
                    defaults:
                      run:
                        shell: bash
                    steps:
                      - run: find . | head -n 1
                """);
        Workflow action = Workflow.of(".github/actions/a/action.yml", """
                runs:
                  using: composite
                  steps:
                    - run: echo done
                    - shell: bash
                      run: echo done
                """);
        Workflow defaults = Workflow.of("b.yml", """
                defaults:
                  run:
                    shell: bash
                jobs:
                  hosted:
                    runs-on: self-hosted
                    steps:
                      - run: find . | head -n 1
                  own:
                    runs-on: ubuntu-latest
                    defaults:
                      run:
                        shell: pwsh
                    steps:
                      - run: find . | head -n 1
                """);
        assertThat(List.of(stepsThatStop(List.of(workflow, defaults)), untold(List.of(workflow, action, defaults))))
                .containsExactly(
                List.of("a.yml j steps[0]: List", "a.yml j steps[1]: List", "a.yml j steps[5]: find . | head -n 1",
                        "a.yml linux steps[0]: find . | head -n 1", "a.yml defaulted steps[0]: find . | head -n 1",
                        "b.yml hosted steps[0]: find . | head -n 1"),
                List.of("a.yml j steps[4]: echo done", "a.yml mixed steps[0]: echo done", "a.yml unnamed steps[0]: echo done",
                        "a.yml hosted steps[0]: echo done", "a.yml hosted steps[1]: echo done",
                        "a.yml hosted steps[2]: echo done", "a.yml computed steps[0]: echo done",
                        "a.yml included steps[0]: echo done", ".github/actions/a/action.yml steps[0]: echo done"));
    }

    /**
     * A scalar is read as GitHub reads it: true and false the only booleans, nothing the only null,
     * and every other plain value, a number, a time or a word YAML 1.1 takes for a boolean, its text;
     * an alias is what its anchor names; a key {@code <<} merges nothing.
     */
    @Test
    void aWorkflowIsReadAsGitHubReadsItsYaml() {
        Workflow read = Workflow.of("a.yml", """
                on: push
                jobs:
                  j:
                    number: 1
                    quoted: '1'
                    word: yes
                    yes: True
                    no: false
                    none: ~
                    time: 2026-01-01
                    anchored: &a { x: 1 }
                    aliased: *a
                    <<: { merged: 1 }
                """);
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("number", "1");
        expected.put("quoted", "1");
        expected.put("word", "yes");
        expected.put("yes", true);
        expected.put("no", false);
        expected.put("none", null);
        expected.put("time", "2026-01-01");
        expected.put("anchored", Map.of("x", "1"));
        expected.put("aliased", Map.of("x", "1"));
        expected.put("<<", Map.of("merged", "1"));
        assertThat(read.jobs().get("j").yaml()).isEqualTo(expected);
    }

    /** Each shell GitHub names is told as what it is, and any other name, or a command, is untold. */
    @Test
    void aShellIsToldByTheNamesGitHubGivesItsOwn() {
        assertThat(Stream.of("bash", "sh", "pwsh", "powershell", "cmd", "python", "bash -e {0}", "zsh", "null")
                .map(Workflow.Shell::named).toList()).containsExactly(Workflow.Shell.BASH, Workflow.Shell.BASH,
                Workflow.Shell.OTHER, Workflow.Shell.OTHER, Workflow.Shell.OTHER, Workflow.Shell.OTHER,
                Workflow.Shell.UNTOLD, Workflow.Shell.UNTOLD, Workflow.Shell.UNTOLD);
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
                .filter(step -> !step.run().isEmpty() && step.shell() == Workflow.Shell.UNTOLD)
                .map(Workflow.Step::where).toList();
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
