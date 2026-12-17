package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A tag can be put on any commit, and a release is not replaced once it is out: every user of the
 * version fetches from it. So the release runs the build on the commit it is made from, and does
 * nothing that publishes or builds a release artifact unless that passed. Nothing runs the release
 * before a tag, so this is held here, and not found by a release that went out from a commit whose
 * tests were never run.
 *
 * <p>Read from the workflow: it calls the build's workflow as its first job, and every other job
 * depends on it, directly or through another.
 */
class NothingIsReleasedFromACommitThatDoesNotPassTheBuildTest {

    private static final String BUILD = "./.github/workflows/build.yml";
    private static final String ACCEPTANCE = "acceptance";

    @Test
    void theBuildCanBeCalledByTheRelease() throws IOException {
        assertThat(Files.readString(Repository.file(".github", "workflows", "build.yml")))
                .contains("workflow_call:");
    }

    @Test
    void theReleaseCallsTheBuildAsItsFirstJob() {
        Map<String, Workflow.Job> jobs = Workflow.named("release.yml").jobs();

        assertThat(jobs).isNotEmpty();
        Workflow.Job first = jobs.values().iterator().next();
        assertThat(first.uses()).as("what the first job of the release runs").isEqualTo(BUILD);
        assertThat(first.needs()).as("and it waits for nothing").isEmpty();
    }

    @Test
    void everyOtherJobOfTheReleaseWaitsForItThroughTheOnesBetween() {
        Map<String, Workflow.Job> jobs = Workflow.named("release.yml").jobs();
        String build = jobs.keySet().iterator().next();

        for (Workflow.Job job : jobs.values()) {
            if (!job.name().equals(build)) {
                assertThat(waitedFor(jobs, job)).as("what %s waits for", job.name()).contains(build);
            }
        }
    }

    /**
     * What a release writes, it writes only once every bundle has been run by the compiler to be
     * published: the job that may write waits for the acceptance, through the jobs between.
     */
    @Test
    void theJobThatWritesWaitsForEveryBundleToBeAccepted() {
        Workflow release = Workflow.named("release.yml");
        Map<String, Workflow.Job> jobs = release.jobs();
        List<Workflow.Job> writers = jobs.values().stream()
                .filter(job -> mayWrite(job.permissions() != null ? job.permissions() : release.permissions()))
                .toList();

        assertThat(writers).as("the jobs that may write").isNotEmpty();
        for (Workflow.Job writer : writers) {
            Set<String> waitedFor = waitedFor(jobs, writer);
            assertThat(waitedFor).as("what %s waits for", writer.name()).contains(ACCEPTANCE);

            // Waiting is not yet requiring success: a job runs after one that failed where its own
            // condition calls a status function, and a job counts as passed when the
            // failure of it or of one of its steps is allowed, which a job that calls a workflow
            // passes on from the jobs of that workflow. Neither is written on the way from the
            // writer to the build. A step's condition is not a job's: a step run after a failure
            // leaves the job failed.
            List<Workflow.Job> onTheWay = new ArrayList<>();
            onTheWay.add(writer);
            waitedFor.forEach(job -> onTheWay.add(jobs.get(job)));
            for (Workflow.Job job : onTheWay) {
                assertThat(runsOnlyAfterSuccess(job.condition()))
                        .as("%s runs only where what it waits for passed: %s", job.name(), job.condition())
                        .isTrue();
                for (Workflow.Job passed : passedOnlyWith(job)) {
                    assertThat(passed.continueOnError()).as("%s passes only where it passes", passed.name())
                            .isIn(null, false);
                    for (Workflow.Step step : passed.steps()) {
                        assertThat(step.continueOnError()).as("%s passes only where its steps pass", step.where())
                                .isIn(null, false);
                    }
                }
            }
        }
    }

    /** The condition is read as GitHub reads it, whichever way the YAML writes it. */
    @ParameterizedTest
    @ValueSource(strings = {
        "if: always()",
        "if: ${{ always() }}",
        "if: >-\n      ${{ always () }}",
        "if: \"!cancelled()\"",
        "if: Always()",
        "if: ${{ !success() }}"
    })
    void aConditionThatRunsAfterAFailureIsReadInEveryForm(String condition) {
        Workflow.Job job = Workflow.of("a release", "jobs:\n  release:\n    " + condition + "\n")
                .jobs().get("release");

        assertThat(runsOnlyAfterSuccess(job.condition())).as(condition).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"permissions: write-all", "permissions:\n      contents: 'write'", ""})
    void aJobThatMayWriteIsFoundInEveryForm(String permissions) {
        Workflow.Job job = Workflow.of("a release", "jobs:\n  release:\n    " + permissions + "\n    runs-on: x\n")
                .jobs().get("release");

        assertThat(mayWrite(job.permissions())).as(permissions).isTrue();
    }

    /**
     * Whether a job with <condition> runs only where every job it waits for passed. GitHub joins
     * {@code success() &&} to a condition only where it calls none of the status functions, and
     * reads a function's name whatever its case and whatever space stands before its parentheses;
     * a condition that calls one, {@code !success()} as much as {@code always()}, says on its own
     * whether a failure stops it. So the condition calls none.
     */
    private static boolean runsOnlyAfterSuccess(String condition) {
        String read = condition.replaceAll("\\s", "").toLowerCase(Locale.ROOT);
        return STATUS_FUNCTIONS.stream().noneMatch(read::contains);
    }

    private static final List<String> STATUS_FUNCTIONS = List.of("success()", "always()", "failure()", "cancelled()");

    /**
     * Whether a job given <permissions> may write: every permission is written, or one of them, and
     * where none is said, the repository's default is given, which may be to write.
     */
    private static boolean mayWrite(Object permissions) {
        if (permissions == null || "write-all".equals(permissions)) {
            return true;
        }
        return permissions instanceof Map<?, ?> each && each.containsValue("write");
    }

    /** Every job <job> waits for, directly or through another. */
    private static Set<String> waitedFor(Map<String, Workflow.Job> jobs, Workflow.Job job) {
        Set<String> waited = new LinkedHashSet<>();
        Deque<String> next = new ArrayDeque<>(job.needs());
        while (!next.isEmpty()) {
            String at = next.pop();
            assertThat(jobs).as("%s waits for a job of this workflow", job.name()).containsKey(at);
            if (waited.add(at)) {
                next.addAll(jobs.get(at).needs());
            }
        }
        return waited;
    }

    /** <job>, and where it calls a workflow of this repository, the jobs of that one, whose result is its. */
    private static List<Workflow.Job> passedOnlyWith(Workflow.Job job) {
        List<Workflow.Job> jobs = new ArrayList<>();
        jobs.add(job);
        if (job.uses().startsWith("./.github/workflows/")) {
            jobs.addAll(Workflow.named(job.uses().substring("./.github/workflows/".length())).jobs().values());
        }
        return jobs;
    }
}
