package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A job of a workflow is a runner of its own, so what one installed is not there in another: a job
 * of the release does not have the Go the build installed. What a job needs is therefore a fact about each
 * job, and is held for each, and not remembered from the one that happened to have it.
 *
 * <p>The Go a job needs is said once, in the {@code go} line of the runtime module's go.mod: a job
 * installs the Go that file names, and a script that runs Go asks whether the Go it has is that
 * ({@code scripts/require-go.sh}) and never lets Go fetch another. Held here from the text of the
 * workflows and the scripts, since nothing runs a release before a tag.
 */
class EveryJobThatRunsGoHasTheGoTheRuntimeModuleNamesTest {

    private static final Pattern RUNS_GO = Pattern
            .compile("scripts/(go-from-the-command-line|verify-go-runtime-release|publish-go-runtime)\\.sh");
    private static final String GO_MOD = "bindings/go/runtime/go.mod";

    @Test
    void aJobThatRunsWhatRunsGoInstallsTheGoTheRuntimeModuleNames() {
        int held = 0;
        for (String workflow : List.of("build.yml", "release.yml")) {
            for (Workflow.Job job : Workflow.named(workflow).jobs().values()) {
                if (job.steps().stream().noneMatch(step -> RUNS_GO.matcher(step.run()).find())) {
                    continue;
                }
                held++;
                assertThat(job.steps()).as("the job %s of %s runs Go", job.name(), workflow)
                        .anyMatch(step -> step.uses().startsWith("actions/setup-go@")
                                && GO_MOD.equals(step.with().get("go-version-file")));
            }
        }
        // The release runs Go only in the build it calls: the Go runtime's tag is published by hand.
        assertThat(held).as("the jobs that run Go, which are the build's").isEqualTo(1);
    }

    @Test
    void noWorkflowSaysWhichGoInAnyWordsOfItsOwn() {
        List<String> saying = Workflow.everyOne().stream()
                .flatMap(workflow -> workflow.steps().stream())
                .filter(step -> step.uses().startsWith("actions/setup-go@"))
                .filter(step -> step.with().containsKey("go-version")
                        || !GO_MOD.equals(step.with().get("go-version-file")))
                .map(Workflow.Step::where)
                .toList();
        assertThat(saying).as("setup-go told a Go other than the runtime module's").isEmpty();
    }

    @Test
    void aScriptThatRunsGoAsksWhetherItHasTheGoItNeeds() throws IOException {
        Pattern goCommand = Pattern.compile("(?m)^[^#\\n]*(?:^|[\\s(`$])go (?:mod|run|vet|test|build|env|list)\\b");
        int held = 0;
        try (Stream<Path> scripts = Files.list(Repository.file("scripts"))) {
            for (Path script : scripts.filter(it -> it.toString().endsWith(".sh")).toList()) {
                if (script.getFileName().toString().equals("require-go.sh")) {
                    continue;
                }
                String text = Files.readString(script);
                if (goCommand.matcher(text).find()) {
                    held++;
                    assertThat(text).as("%s runs Go", script.getFileName()).contains("require-go.sh");
                }
            }
        }
        assertThat(held).as("the scripts that run Go").isEqualTo(4);
    }

    @Test
    void theGuardHoldsGoToTheToolchainInstalledAndToWhatTheModuleNames() throws IOException {
        String guard = Files.readString(Repository.file("scripts", "require-go.sh"));

        assertThat(guard).contains("export GOTOOLCHAIN=local").contains("bindings/go/runtime/go.mod");
    }
}
