package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
 * seconds a verification gave it, and the verification said the server did not start. So the one
 * shape of a wait is let through, and every other sleep is refused, however it is written: a
 * {@code sleep} is only ever the pause of a {@code while} or {@code until} loop that counts nothing,
 * in its condition or its body, by {@link #COUNTS}. A {@code for} or {@code select} that sleeps counts
 * the items it goes through, and a sleep outside a loop waits for a time the script chose.
 *
 * <p>A wait is a sleep, or a question whether a process still runs; every step of a job that runs
 * one, written in its own {@code run}, in a script it runs, directly or through another, or in a
 * composite action it uses, says how long it may take, or its job does. Of a step, what bash runs is
 * read, as {@link Scripts#runs} reads it.
 */
class NoWaitEndsAfterACountOfTriesTest {

    /** What counts: arithmetic, a comparison of numbers, the shell's count of seconds, a sequence. */
    private static final Pattern COUNTS = Pattern.compile(
            "\\$\\(\\(|\\(\\(|\\blet\\s|\\bexpr\\s|\\bSECONDS\\b|\\s-(?:lt|le|gt|ge|eq|ne)\\s|\\bseq\\b");

    private static final Pattern A_PROCESS_STILL_RUNS = Pattern.compile("\\s-0(?:\\s|$)");

    @Test
    void noSleepIsButThePauseOfALoopThatCountsNothing() {
        Map<String, List<Scripts.Part>> scripts = new LinkedHashMap<>();
        for (Scripts.Command command : Scripts.commands()) {
            scripts.computeIfAbsent(Scripts.said(command.script()), it -> new ArrayList<>()).addAll(command.parts());
        }
        List<String> counted = new ArrayList<>();
        scripts.forEach((script, parts) -> counted.addAll(counted(script, parts)));
        for (Scripts.Run run : Scripts.runs(Workflow.everyOne())) {
            counted.addAll(counted(run.step().where(), run.parts()));
        }
        assertThat(counted).as("sleeps that wait for a count of tries, or for a time chosen").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "for i in $(seq 1 30); do\n  [ -s port ] && break\n  sleep 1\ndone",
        "for i in {1..30}; do sleep 1; done",
        "for ((i = 0; i < 30; i++)); do\n  [ -s port ] && break\n  sleep 1\ndone",
        "tries=0\nwhile [ ! -s port ] && [ \"$tries\" -lt 30 ]; do\n  sleep 1\n  tries=$((tries + 1))\ndone",
        "for i in 1 2 3 4 5; do\n  curl -sf x && break\n  sleep 2\ndone",
        "n=30\nuntil [ -s port ]; do\n  n=$((n - 1))\n  [ \"$n\" -eq 0 ] && exit 1\n  sleep 1\ndone",
        "while [ ! -s port ]; do\n  :\ndone\nsleep 5"
    })
    void aSleepThatIsNotTheWaitOfALoopThatCountsNothingIsFound(String text) {
        assertThat(counted(text)).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "while [ ! -s port ] && kill -0 \"$pid\" 2>/dev/null; do\n  sleep 0.02\ndone",
        "while true; do\n  case \"$(state)\" in\n    DONE) exit 0 ;;\n  esac\n  sleep 10\ndone",
        "for f in *.jar; do\n  echo \"$f\"\ndone"
    })
    void theWaitOfALoopThatCountsNothingIsNotFound(String text) {
        assertThat(counted(text)).isEmpty();
    }

    private static List<String> counted(String text) {
        return counted("a.sh", Scripts.commands(Path.of("a.sh"), text.lines().toList()).stream()
                .flatMap(it -> it.parts().stream()).toList());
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
     * its own; and not inside the action, where GitHub reads no timeout-minutes. A run pwsh runs is
     * not bash's, and a comment that names a script runs none.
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
                      - run: "# verify.sh"
                      - shell: pwsh
                        run: Start-Sleep 1; while ($true) { sleep 1 }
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
                "a.yml twice steps[0]: ./.github/actions/verify-cache");
    }

    /**
     * A script is one of a list, by its path, and what waits is a file name any of them has: two
     * scripts of one name are both read, in either order, a script that runs one that waits waits,
     * and one that names it in a comment does not.
     */
    @Test
    void everyScriptOfANameIsReadForWhetherItWaits() {
        Script waiting = script("scripts/verify.sh", "while [ ! -s port ]; do sleep 1; done");
        Script not = script(".github/actions/a/verify.sh", "echo done");
        Script running = script("scripts/release.sh", "\"$here/verify.sh\"");
        Script saying = script("scripts/notes.sh", "# not verify.sh\necho done");
        assertThat(List.of(waitingNames(List.of(waiting, not, running, saying)),
                waitingNames(List.of(saying, running, not, waiting))))
                .containsExactly(Set.of("verify.sh", "release.sh"), Set.of("verify.sh", "release.sh"));
    }

    private static Script script(String path, String text) {
        return new Script(Path.of(path), Scripts.commands(Path.of(path), text.lines().toList()));
    }

    /** A loop being read: its reserved word, its parts so far, and how many sleeps are its own. */
    private static final class Loop {

        final String kind;
        final List<Scripts.Part> parts = new ArrayList<>();
        int sleeps;

        Loop(String kind) {
            this.kind = kind;
        }
    }

    /**
     * What, of <parts>, a list of the shell of <where> in the order the shell reads it, and of the
     * groups they hold, sleeps other than as the pause of a while or until loop that counts nothing.
     */
    private static List<String> counted(String where, List<Scripts.Part> parts) {
        List<String> counted = new ArrayList<>();
        Deque<Loop> loops = new ArrayDeque<>();
        for (Scripts.Part part : parts) {
            String command = part.command();
            loops.forEach(loop -> loop.parts.add(part));
            if (!part.loop().isEmpty()) {
                Loop loop = new Loop(part.loop());
                loop.parts.add(part);
                loops.push(loop);
            } else if (command.equals("done") && !loops.isEmpty()) {
                Loop loop = loops.pop();
                if (loop.sleeps > 0 && !loop.kind.equals("while") && !loop.kind.equals("until")) {
                    counted.add(where + ": a " + loop.kind + " loop that sleeps, a wait that gives up after a count of tries");
                } else if (loop.sleeps > 0 && loop.parts.stream().anyMatch(it -> COUNTS.matcher(it.code()).find())) {
                    counted.add(where + ": a " + loop.kind
                            + " loop that sleeps and counts, a wait that gives up after a count of tries");
                }
            } else if (command.equals("sleep")) {
                if (loops.isEmpty()) {
                    counted.add(where + ": a sleep that is no loop's pause, a wait for a time the script chose");
                } else {
                    loops.peek().sleeps++;
                }
            }
            for (Scripts.Group group : part.groups()) {
                counted.addAll(counted(where, group.parts()));
            }
        }
        if (!loops.isEmpty()) {
            counted.add(where + ": a loop this does not see the end of");
        }
        return counted;
    }

    /** Whether <parts>, or what they hold, wait: a sleep, or a question whether a process still runs. */
    private static boolean waits(List<Scripts.Part> parts) {
        return parts.stream().flatMap(Scripts.Part::andWhatItHolds).anyMatch(part -> {
            String command = part.command();
            return command.equals("sleep") || (command.equals("kill") && A_PROCESS_STILL_RUNS.matcher(part.own()).find());
        });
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

    private static List<String> unbounded(List<Waiting> waiting) {
        return waiting.stream().filter(it -> !it.bounded()).map(Waiting::where).toList();
    }

    private static boolean waits(Workflow.Step step, Set<String> scripts, Set<String> actions) {
        if (actions.stream().anyMatch(step::uses)) {
            return true;
        }
        if (step.run().isEmpty() || !step.runByBash()) {
            return false;
        }
        List<Scripts.Command> commands = Scripts.commands(Path.of(step.where()), step.run().lines().toList());
        String code = commands.stream().map(Scripts.Command::code).collect(Collectors.joining("\n"));
        return waits(commands.stream().flatMap(it -> it.parts().stream()).toList())
                || scripts.stream().anyMatch(code::contains);
    }

    /** A script, by its path, and its commands as {@link Scripts} reads them. */
    private record Script(Path path, List<Scripts.Command> commands) {

        /** What another names it by: its file name, which two scripts may share. */
        String name() {
            return path.getFileName().toString();
        }
    }

    /**
     * The names of <scripts> that wait, and of the ones that run them: a command, not a comment, of
     * one names the other by its file name, which two scripts may share, so a name waits where any
     * script of that name does. That is more than the script a step runs where two share a name, and
     * asks a step that runs the other to say how long it may take: what a name runs is not read here.
     */
    private static Set<String> waitingNames(List<Script> scripts) {
        Set<String> waiting = new LinkedHashSet<>();
        for (Script script : scripts) {
            if (waits(script.commands().stream().flatMap(it -> it.parts().stream()).toList())) {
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
