package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    void theReleaseCallsTheBuildAsItsFirstJob() throws IOException {
        Map<String, String> jobs = jobs();

        assertThat(jobs).isNotEmpty();
        String first = jobs.keySet().iterator().next();
        assertThat(jobs.get(first)).as("the first job of the release").contains("uses: " + BUILD);
        assertThat(needs(jobs.get(first))).as("and it waits for nothing").isNull();
    }

    @Test
    void everyOtherJobOfTheReleaseWaitsForItThroughTheOnesBetween() throws IOException {
        Map<String, String> jobs = jobs();
        String build = jobs.keySet().iterator().next();

        for (Map.Entry<String, String> job : jobs.entrySet()) {
            if (job.getKey().equals(build)) {
                continue;
            }
            String at = job.getKey();
            for (int steps = 0; !at.equals(build); steps++) {
                assertThat(steps).as("%s reaches the build through what it needs", job.getKey())
                        .isLessThan(jobs.size());
                String next = needs(jobs.get(at));
                assertThat(next).as("what %s waits for", at).isNotNull();
                assertThat(jobs).as("%s needs a job of this workflow", at).containsKey(next);
                at = next;
            }
        }
    }

    /**
     * What a release writes, it writes only once every bundle has been run by the compiler to be
     * published: the job that may write waits for the acceptance, through the jobs between.
     */
    @Test
    void theJobThatWritesWaitsForEveryBundleToBeAccepted() throws IOException {
        Map<String, String> jobs = jobs();
        List<String> writers = jobs.entrySet().stream()
                .filter(job -> job.getValue().contains("contents: write"))
                .map(Map.Entry::getKey)
                .toList();

        assertThat(writers).as("the jobs that may write").isNotEmpty();
        for (String writer : writers) {
            List<String> waitedFor = new ArrayList<>();
            for (String at = needs(jobs.get(writer)); at != null; at = needs(jobs.get(at))) {
                waitedFor.add(at);
            }
            assertThat(waitedFor).as("what %s waits for", writer).contains(ACCEPTANCE);

            // Waiting is not yet requiring success: a job runs after one that failed where its own
            // condition asks always(), failure() or cancelled(), and a job counts as passed when the
            // failure of it or of one of its steps is allowed. Neither is written on the way from the
            // writer to the build. A step's condition is not a job's: a step run after a failure
            // leaves the job failed.
            List<String> onTheWay = new ArrayList<>(waitedFor);
            onTheWay.add(writer);
            for (String job : onTheWay) {
                Matcher condition = JOB_CONDITION.matcher(jobs.get(job));
                while (condition.find()) {
                    assertThat(condition.group(1)).as("the condition %s runs on", job)
                            .doesNotContain("always()", "failure()", "cancelled()");
                }
                assertThat(jobs.get(job)).as("%s passes only where it and what it waits for pass", job)
                        .doesNotContain("continue-on-error");
            }
        }
    }

    /** A job's own condition, at the indentation of its keys, and not a step's. */
    private static final Pattern JOB_CONDITION = Pattern.compile("(?m)^ {4}if:(.*)$");

    private static Map<String, String> jobs() throws IOException {
        return ReleaseWorkflow.jobs();
    }

    private static String needs(String job) {
        return ReleaseWorkflow.needs(job);
    }
}
