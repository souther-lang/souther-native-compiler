package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A command a publisher runs on one of its own repositories runs there. {@code git -C <repository>}
 * works on the repository GIT_DIR names where the environment names one, as it does in a hook or
 * anything else Git runs: the Go publisher, run so, fetched the tag it was to read in a repository of
 * its own into this clone instead, shallow, and cut its history. So no publisher, and nothing it
 * sources, runs {@code git -C}; it runs {@code git_in} (scripts/git-alone.sh), which leaves out what
 * Git itself leaves out when it runs in another repository, or {@code git_alone}.
 */
class EveryCommandOnARepositoryOfItsOwnRunsThereTest {

    private static final Pattern HELD = Pattern.compile(
            "asking\\.sh|[a-z]+-runtime\\.sh|verifying\\.sh|publish-[a-z]+-runtime\\.sh|[a-z]+-cart-example\\.sh");

    private static final Pattern ELSEWHERE = Pattern.compile("(?:^|[\\s;&|(\"])git(?:\\s+-c\\s+\\S+)*\\s+-C\\s");

    @Test
    void noPublisherRunsGitElsewhereAsTheEnvironmentWouldSendIt() {
        assertThat(sent(Scripts.commands().stream()
                .filter(it -> HELD.matcher(it.script().getFileName().toString()).matches())
                .toList()))
                .as("git -C in what publishes, which GIT_DIR would send elsewhere").isEmpty();
    }

    /** A command is read whole, and not up to its first line, which an and may end. */
    @Test
    void aGitOnTheLineAnAndGoesOnWithIsFound() {
        assertThat(sent(Scripts.commands(Path.of("a.sh"), List.of("prepare &&", "    git -C \"$r\" fetch origin"))))
                .hasSize(1);
    }

    private static List<String> sent(List<Scripts.Command> commands) {
        return commands.stream().filter(it -> ELSEWHERE.matcher(it.code()).find()).map(Scripts.Command::where).toList();
    }
}
