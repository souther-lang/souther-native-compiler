package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A wait on a process a script started, for a server to listen or a download to begin, is two
 * questions with two owners. Whether what it waits for is ready, or has stopped, is the script's to
 * ask, and it asks for as long as that is running. How long it may take is the workflow's to say, as
 * a {@code timeout-minutes}, which ends a wait on what hangs. GitHub reads one of a job and of a job's
 * step, and of nothing in a composite action, so that is where it is said.
 *
 * <p>A script that gives up after a count of tries says the second in place of the workflow, and
 * says it for a machine it has not seen: a macOS runner's first Python took more than the ten
 * seconds a verification gave it, and the verification said the server did not start. So no
 * script counts its tries, and every step of a job that runs a script that waits on a process,
 * directly, through another script or through a composite action, says how long it may take, or its
 * job does.
 */
class NoWaitEndsAfterACountOfTriesTest {

    /** A loop over a count, by seq or a brace range, that sleeps before its done. */
    private static final Pattern COUNTED_WAIT = Pattern.compile(
            "\\bfor\\s+\\w+\\s+in\\s+(?:\\$\\(seq\\b[^)]*\\)|\\{\\d+\\.\\.\\d+\\})\\s*;?\\s*do\\b(?:(?!\\bdone\\b).)*\\bsleep\\b",
            Pattern.DOTALL);

    /** A wait on a process: asking whether it is still running. */
    private static final Pattern WAITS_ON_A_PROCESS = Pattern.compile("\\bkill\\s+-0\\b");

    @Test
    void noScriptGivesUpAWaitAfterACountOfTries() {
        List<String> counted = new ArrayList<>();
        for (Path script : Scripts.shell()) {
            if (COUNTED_WAIT.matcher(Scripts.code(script)).find()) {
                counted.add(script.getFileName().toString());
            }
        }
        for (Workflow workflow : Workflow.everyOne()) {
            for (Workflow.Step step : workflow.steps()) {
                if (COUNTED_WAIT.matcher(Scripts.code(step.run())).find()) {
                    counted.add(step.where());
                }
            }
        }
        assertThat(counted).as("waits that give up after a count of tries").isEmpty();
    }

    @Test
    void everyStepThatWaitsOnAProcessSaysHowLongItMayTake() {
        Set<String> waiting = scriptsThatWait();
        assertThat(waiting).as("scripts that wait on a process").isNotEmpty();
        assertThat(unbounded(waiting, Workflow.everyOne()))
                .as("steps that run a wait on a process, and neither they nor their job say timeout-minutes").isEmpty();
    }

    /**
     * A wait run through a composite action is bounded where a job uses the action, by the step or
     * by the job, and not inside the action, where GitHub reads no timeout-minutes.
     */
    @Test
    void aWaitRunThroughAnActionIsBoundedWhereAJobRunsIt() {
        Workflow action = Workflow.of(".github/actions/verify-cache/action.yml", """
                runs:
                  using: composite
                  steps:
                    - shell: bash
                      run: ${{ github.action_path }}/verify.sh
                """);
        Workflow workflow = Workflow.of("a.yml", """
                jobs:
                  step:
                    steps:
                      - uses: ./.github/actions/verify-cache
                        timeout-minutes: 3
                  job:
                    timeout-minutes: 10
                    steps:
                      - uses: ./.github/actions/verify-cache
                  neither:
                    steps:
                      - uses: ./.github/actions/verify-cache
                """);
        assertThat(unbounded(Set.of("verify.sh"), List.of(action, workflow)))
                .containsExactly("a.yml neither: ./.github/actions/verify-cache");
    }

    /**
     * The steps of a job, of <workflows>, that run a wait on a process, and neither say how long
     * they may take nor are in a job that does. A step runs one where what it runs names one of
     * <waiting>, the scripts that wait, or where it uses a composite action, of <workflows>, a step
     * of which runs one.
     */
    private static List<String> unbounded(Set<String> waiting, List<Workflow> workflows) {
        Set<String> actions = new LinkedHashSet<>();
        int before;
        do {
            before = actions.size();
            for (Workflow workflow : workflows) {
                if (workflow.isAction() && workflow.steps().stream().anyMatch(step -> waits(step, waiting, actions))) {
                    actions.add(workflow.usedAs());
                }
            }
        } while (actions.size() > before);
        List<String> unbounded = new ArrayList<>();
        for (Workflow workflow : workflows) {
            for (Workflow.Job job : workflow.jobs().values()) {
                if (job.yaml().containsKey("timeout-minutes")) {
                    continue;
                }
                for (Workflow.Step step : job.steps()) {
                    if (waits(step, waiting, actions) && !step.yaml().containsKey("timeout-minutes")) {
                        unbounded.add(workflow.name() + " " + step.where());
                    }
                }
            }
        }
        return unbounded;
    }

    private static boolean waits(Workflow.Step step, Set<String> scripts, Set<String> actions) {
        String runs = Scripts.code(step.run());
        return scripts.stream().anyMatch(runs::contains) || actions.stream().anyMatch(step::uses);
    }

    /**
     * The scripts that wait on a process, and the ones that run them, by name: a command, not a
     * comment, of one names the other.
     */
    private static Set<String> scriptsThatWait() {
        Set<String> waiting = new LinkedHashSet<>();
        for (Scripts.Command command : Scripts.commands()) {
            if (WAITS_ON_A_PROCESS.matcher(command.text()).find()) {
                waiting.add(command.script().getFileName().toString());
            }
        }
        int before;
        do {
            before = waiting.size();
            for (Scripts.Command command : Scripts.commands()) {
                if (waiting.stream().anyMatch(command.text()::contains)) {
                    waiting.add(command.script().getFileName().toString());
                }
            }
        } while (waiting.size() > before);
        return waiting;
    }
}
