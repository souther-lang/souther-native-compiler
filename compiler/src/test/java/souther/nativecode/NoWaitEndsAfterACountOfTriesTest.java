package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A wait, for a server to listen, a download to begin or a service to answer, is two questions with
 * two owners. Whether what it waits for is ready, or has stopped, is the shell's that waits, and it
 * asks for as long as that is running. How long it may take is the workflow's to say, as a
 * {@code timeout-minutes}, which ends a wait on what hangs. GitHub reads one of a job and of a job's
 * step, and of nothing in a composite action, so that is where it is said.
 *
 * <p>A script that gives up after a count of tries says the second in place of the workflow, and
 * says it for a machine it has not seen: a macOS runner's first Python took more than the ten
 * seconds a verification gave it, and the verification said the server did not start. So nothing
 * counts its tries. A wait found is a loop that sleeps until something is so, and a question whether
 * a process still runs; every step of a job that runs one found, written in its own {@code run} that
 * bash runs, in a script its run names, directly or through another and whatever shell runs it, or
 * in a composite action it uses, says how long it may take, or its job does.
 *
 * <p>Both are lints over the shell: a wait is found by the forms written here, and a count of tries
 * by a {@code for} over {@code $(seq …)} or {@code {1..N}} that sleeps. A script is found to be run
 * where its file name is in what runs it, and a script run by a name built some other way is not. A
 * wait written another way, or run so, is not found, and nothing is promised of it: the waits asked
 * to be bounded are the ones found, and every one of those is asked of. What the shell does is held
 * by running it, and by shellcheck in CI.
 */
class NoWaitEndsAfterACountOfTriesTest {

    /** A loop over a count, by seq or a brace range, that sleeps before its done. */
    private static final Pattern COUNTED_WAIT = Pattern.compile(
            "\\bfor\\s+\\w+\\s+in\\s+(?:\\$\\(seq\\b[^)]*\\)|\\{\\d+\\.\\.\\d+\\})\\s*;?\\s*do\\b(?:(?!\\bdone\\b).)*\\bsleep\\b",
            Pattern.DOTALL);

    /** A wait: asking whether a process still runs, or a loop that sleeps before its done. */
    private static final Pattern WAITS = Pattern.compile(
            "\\bkill\\s+-0\\b|\\b(?:while|until)\\b(?:(?!\\bdone\\b).)*\\bsleep\\b", Pattern.DOTALL);

    @Test
    void noScriptGivesUpAWaitAfterACountOfTries() {
        List<String> counted = new ArrayList<>();
        for (Path script : Scripts.shell()) {
            if (COUNTED_WAIT.matcher(Scripts.code(script)).find()) {
                counted.add(Repository.root().relativize(script).toString());
            }
        }
        for (Workflow workflow : Workflow.everyOne()) {
            for (Workflow.Step step : workflow.steps()) {
                if (COUNTED_WAIT.matcher(bashRun(step)).find()) {
                    counted.add(step.where());
                }
            }
        }
        assertThat(counted).as("waits that give up after a count of tries").isEmpty();
    }

    @Test
    void everyStepThatWaitsSaysHowLongItMayTake() {
        List<Script> scripts = Scripts.shell().stream().map(it -> new Script(it, Scripts.commands(it))).toList();
        List<Waiting> waiting = stepsThatWait(waitingNames(scripts), Workflow.everyOne());
        assertThat(waiting).as("steps of a job that wait").isNotEmpty();
        assertThat(unbounded(waiting))
                .as("steps that run a wait, and neither they nor their job say timeout-minutes").isEmpty();
    }

    /**
     * A wait is bounded where a job runs it, by the step or by the job, whether the step's own run
     * writes it, a script it runs does, or a composite action it uses does, in a run or a script of
     * its own; and not inside the action, where GitHub reads no timeout-minutes.
     */
    @Test
    void aWaitIsBoundedWhereAJobRunsItWhereverItIsWritten() {
        Workflow byScript = Workflow.of(".github/actions/verify-cache/action.yml", """
                runs:
                  using: composite
                  steps:
                    - shell: bash
                      run: ${{ github.action_path }}/verify.sh
                """);
        Workflow inline = Workflow.of(".github/actions/maven/listen/action.yml", """
                runs:
                  using: composite
                  steps:
                    - shell: bash
                      run: |
                        while kill -0 "$pid" 2>/dev/null; do
                          sleep 1
                        done
                """);
        Workflow workflow = Workflow.of("a.yml", """
                jobs:
                  step:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: ./.github/actions/verify-cache
                        timeout-minutes: 3
                  job:
                    runs-on: ubuntu-latest
                    timeout-minutes: 10
                    steps:
                      - uses: ./.github/actions/verify-cache
                      - run: until [ -s port ]; do sleep 1; done
                  neither:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: ./.github/actions/verify-cache
                      - uses: ./.github/actions/maven/listen
                      - run: ./verify.sh
                      - name: Wait for the server
                        run: |
                          while kill -0 "$pid" 2>/dev/null; do
                            sleep 1
                          done
                      - run: echo none
                      - shell: pwsh
                        run: Start-Sleep 1; while ($true) { sleep 1 }
                      - shell: pwsh
                        run: bash ./verify.sh
                  twice:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: ./.github/actions/verify-cache
                      - uses: ./.github/actions/verify-cache
                        timeout-minutes: 3
                """);
        assertThat(unbounded(stepsThatWait(Set.of("verify.sh"), List.of(byScript, inline, workflow)))).containsExactly(
                "a.yml neither steps[0]: ./.github/actions/verify-cache",
                "a.yml neither steps[1]: ./.github/actions/maven/listen",
                "a.yml neither steps[2]: ./verify.sh",
                "a.yml neither steps[3]: Wait for the server",
                "a.yml neither steps[6]: bash ./verify.sh",
                "a.yml twice steps[0]: ./.github/actions/verify-cache");
    }

    /**
     * A script is one of a list, by its path, and what waits is a file name any of them has: two
     * scripts of one name are both read, in either order, and a script that runs one that waits waits.
     */
    @Test
    void everyScriptOfANameIsReadForWhetherItWaits() {
        Script waiting = script("scripts/verify.sh", "while [ ! -s port ]; do sleep 1; done");
        Script not = script(".github/actions/a/verify.sh", "echo done");
        Script running = script("scripts/release.sh", "\"$here/verify.sh\"");
        assertThat(List.of(waitingNames(List.of(waiting, not, running)), waitingNames(List.of(running, not, waiting))))
                .containsExactly(Set.of("verify.sh", "release.sh"), Set.of("verify.sh", "release.sh"));
    }

    private static Script script(String path, String text) {
        return new Script(Path.of(path), Scripts.commands(Path.of(path), text.lines().toList()));
    }

    /**
     * A step of a job that runs a wait, by what it is said as, and whether it or its job says how
     * long it may take. Two steps may be said alike, so each is one of a list, and never a key.
     */
    private record Waiting(String where, boolean bounded) {
    }

    /**
     * The steps of a job, of <workflows>, that run a wait, each with whether it or its job says how
     * long it may take. A step runs one where its own run waits, where what it runs names one of
     * <scripts>, the scripts that wait, or where it uses a composite action, of <workflows>, a step
     * of which runs one.
     */
    private static List<Waiting> stepsThatWait(Set<String> scripts, List<Workflow> workflows) {
        Set<String> actions = new LinkedHashSet<>();
        int before;
        do {
            before = actions.size();
            for (Workflow workflow : workflows) {
                if (workflow.isAction() && workflow.steps().stream().anyMatch(step -> waits(step, scripts, actions))) {
                    actions.add(workflow.usedAs());
                }
            }
        } while (actions.size() > before);
        List<Waiting> waiting = new ArrayList<>();
        for (Workflow workflow : workflows) {
            for (Workflow.Job job : workflow.jobs().values()) {
                for (Workflow.Step step : job.steps()) {
                    if (waits(step, scripts, actions)) {
                        waiting.add(new Waiting(workflow.name() + " " + step.where(),
                                job.yaml().containsKey("timeout-minutes") || step.yaml().containsKey("timeout-minutes")));
                    }
                }
            }
        }
        return waiting;
    }

    /** What bash runs of <step>: its run with no comment line, or "" where another shell runs it. */
    private static String bashRun(Workflow.Step step) {
        return step.runByBash() ? Scripts.code(step.run()) : "";
    }

    private static List<String> unbounded(List<Waiting> waiting) {
        return waiting.stream().filter(it -> !it.bounded()).map(Waiting::where).toList();
    }

    /**
     * Whether <step> runs a wait that is found: one written in what bash runs of it, which is read as
     * shell; a script of <scripts> named in its run, whatever shell runs it, since any of them can
     * run a script; or an action of <actions> it uses.
     */
    private static boolean waits(Workflow.Step step, Set<String> scripts, Set<String> actions) {
        String runs = Scripts.code(step.run());
        return WAITS.matcher(bashRun(step)).find() || scripts.stream().anyMatch(runs::contains)
                || actions.stream().anyMatch(step::uses);
    }

    /** A script, by its path, and its commands as {@link Scripts} reads them. */
    private record Script(Path path, List<Scripts.Command> commands) {

        /** What another names it by: its file name, which two scripts may share. */
        String name() {
            return path.getFileName().toString();
        }
    }

    /**
     * The names of <scripts> that wait, by what they run, their commands one after another, since a
     * loop is several; and of the ones that run them: a command, not a comment, of one names the
     * other by its file name, which two scripts may share, so a name waits where any script of that
     * name does. That is more than the script a step runs where two share a name, and asks a step that
     * runs the other to say how long it may take: what a name runs is not read here.
     */
    private static Set<String> waitingNames(List<Script> scripts) {
        Set<String> waiting = new LinkedHashSet<>();
        for (Script script : scripts) {
            String code = script.commands().stream().map(Scripts.Command::code).collect(Collectors.joining("\n"));
            if (WAITS.matcher(code).find()) {
                waiting.add(script.name());
            }
        }
        int before;
        do {
            before = waiting.size();
            for (Script script : scripts) {
                if (script.commands().stream().anyMatch(command -> waiting.stream().anyMatch(command.code()::contains))) {
                    waiting.add(script.name());
                }
            }
        } while (waiting.size() > before);
        return waiting;
    }
}
