package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The platforms a bundle is published for are written by the compiler, which picks the bundle for the
 * platform it runs on; by the release workflow, which builds one for each and accepts each on the
 * runner it was built on; and by the script that packs it. Nothing runs the release workflow before a release, so a platform named in
 * one and not another would be found when a user on it is told there is no driver for them.
 */
class ThePlatformsAReleaseBuildsAreTheOnesTheCompilerNamesTest {

    private static final Pattern ACCEPTED = Pattern.compile(
            "^\\s*(linux-[a-z0-9_]+ \\| .*?)\\) ;;\\s*$", Pattern.MULTILINE);

    @Test
    void theReleaseWorkflowBuildsABundleForEachOfThemOnce() throws IOException {
        List<String> built = ReleaseWorkflow.platformsAndRunners(ReleaseWorkflow.jobs().get("bundle"))
                .stream().map(Map.Entry::getKey).toList();

        assertThat(built).doesNotHaveDuplicates();
        assertThat(new TreeSet<>(built)).isEqualTo(new TreeSet<>(NativeBundle.PLATFORMS));
    }

    /**
     * Each bundle is accepted on the runner it was built on, given that bundle alone and told which
     * platform it is: read from each job's own matrix, so that one job's entry cannot stand in for
     * the other's.
     */
    @Test
    void everyBundleIsAcceptedOnThePlatformItIsBuiltFor() throws IOException {
        Map<String, String> jobs = ReleaseWorkflow.jobs();
        String acceptance = jobs.get("acceptance");

        assertThat(ReleaseWorkflow.platformsAndRunners(acceptance))
                .isEqualTo(ReleaseWorkflow.platformsAndRunners(jobs.get("bundle")));
        assertThat(acceptance).as("the acceptance is given its own platform's bundle")
                .contains("name: bundle-${{ matrix.platform }}")
                .doesNotContain("pattern: bundle-*")
                .contains("scripts/testkit-acceptance.sh maven-repo \"${GITHUB_REF_NAME#v}\" dist \"${{ matrix.platform }}\"");
    }

    @Test
    void thePackingScriptAcceptsEachOfThem() throws IOException {
        String script = Files.readString(Repository.file("scripts", "package-native-bundle.sh"));
        Matcher accepted = ACCEPTED.matcher(script);

        assertThat(accepted.find()).as("the case that names the platforms").isTrue();
        List<String> named = List.of(accepted.group(1).split("\\s*\\|\\s*"));
        assertThat(new TreeSet<>(named)).isEqualTo(new TreeSet<>(NativeBundle.PLATFORMS));
    }

    @Test
    void theChecksumScriptReadsEachOfThem() throws IOException {
        String script = Files.readString(Repository.file("scripts", "record-release-checksums.sh"));

        for (String platform : NativeBundle.PLATFORMS) {
            String[] parts = platform.split("-");
            assertThat(script).as("the pattern that reads %s", platform)
                    .contains(parts[0]).contains(parts[1]);
        }
    }

    @Test
    void theNameTheCompilerGivesThePlatformItRunsOnIsOneOfThem() throws Exception {
        assertThat(NativeBundle.PLATFORMS).contains(NativeBundle.platform("Mac OS X", "aarch64"),
                NativeBundle.platform("Mac OS X", "x86_64"), NativeBundle.platform("Linux", "amd64"),
                NativeBundle.platform("Linux", "aarch64"));
    }
}
