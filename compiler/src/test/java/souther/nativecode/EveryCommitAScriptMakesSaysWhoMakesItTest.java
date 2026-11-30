package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A commit a script makes says who makes it. Git that is not told guesses a name from the machine,
 * which it can on one runner and cannot on another, so a script that left it to Git passed on macOS
 * and failed on Ubuntu; and a commit published to a mirror is to be made of what it publishes, not
 * of whoever ran the script. So every {@code git commit} and {@code git commit-tree} in a script, run
 * by Git or by {@code git_alone}, is a command that names its author and its committer, by name and
 * by address, itself.
 */
class EveryCommitAScriptMakesSaysWhoMakesItTest {

    private static final Pattern COMMITS = Pattern.compile(
            "(?:^|[\\s;&|(])git(?:_alone\\b.*?\\s--)?(?:\\s+-[cC]\\s+\\S+)*\\s+commit(?:-tree)?(?:\\s|$)");

    private static final List<String> SAYS = List.of(
            "GIT_AUTHOR_NAME=", "GIT_AUTHOR_EMAIL=", "GIT_COMMITTER_NAME=", "GIT_COMMITTER_EMAIL=");

    @Test
    void everyCommitAScriptMakesNamesItsAuthorAndItsCommitter() {
        List<String> unsaid = Scripts.commands().stream()
                .filter(it -> COMMITS.matcher(it.text()).find())
                .filter(it -> !SAYS.stream().allMatch(it.text()::contains))
                .map(Scripts.Command::where)
                .toList();
        assertThat(unsaid).as("commits a script makes that leave who makes them to Git").isEmpty();
    }
}
