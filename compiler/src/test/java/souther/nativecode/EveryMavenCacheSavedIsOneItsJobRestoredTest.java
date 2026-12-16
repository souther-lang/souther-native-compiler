package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The save of a job's Maven cache reads what the restore of it recorded, under the cache's name, and
 * where it finds no record it saves nothing and says the job was not restored, which a job that
 * failed before its restore makes true. A save named otherwise than the job's restore would say the
 * same on every run of a job that was restored, and the cache would never be saved again. So the
 * save names a cache the same job restored, earlier.
 */
class EveryMavenCacheSavedIsOneItsJobRestoredTest {

    private static final String RESTORE = "./.github/actions/maven-repository-restore";
    private static final String SAVE = "./.github/actions/maven-repository-save";

    @Test
    void everySaveIsOfACacheItsJobRestoredBefore() {
        List<String> unrestored = new ArrayList<>();
        int saves = 0;
        for (Workflow workflow : Workflow.everyOne()) {
            for (Workflow.Job job : workflow.jobs().values()) {
                List<Object> restored = new ArrayList<>();
                for (Workflow.Step step : job.steps()) {
                    if (step.uses().equals(RESTORE)) {
                        restored.add(step.with().get("cache"));
                    } else if (step.uses().equals(SAVE)) {
                        saves++;
                        if (!restored.contains(step.with().get("cache"))) {
                            unrestored.add(workflow.name() + " " + step.where() + ": " + step.with().get("cache"));
                        }
                    }
                }
            }
        }
        assertThat(saves).as("saves of a Maven cache found").isPositive();
        assertThat(unrestored).as("saves of a cache the job did not restore before").isEmpty();
    }
}
