package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A commit a script makes says who makes it. Git that is not told guesses a name from the machine,
 * which it can on one runner and cannot on another, so a script that left it to Git passed on macOS
 * and failed on Ubuntu; and a commit published to a mirror is to be made of what it publishes, not
 * of whoever ran the script. So every {@code git commit} and {@code git commit-tree} in a script, run
 * by Git or by {@code git_alone}, is a simple command that names its author and its committer, by
 * name and by address, itself: what another command of its list or its pipeline is told, or the
 * command it is substituted in, is not what it is told.
 */
class EveryCommitAScriptMakesSaysWhoMakesItTest {

    private static final Pattern COMMITS = Pattern.compile(
            "(?:^|[\\s;&|(])git(?:_alone\\b.*?\\s--)?(?:\\s+-[cC]\\s+\\S+)*\\s+commit(?:-tree)?(?:\\s|$)");

    private static final List<String> SAYS = List.of(
            "GIT_AUTHOR_NAME=", "GIT_AUTHOR_EMAIL=", "GIT_COMMITTER_NAME=", "GIT_COMMITTER_EMAIL=");

    @Test
    void everyCommitAScriptMakesNamesItsAuthorAndItsCommitter() {
        assertThat(unsaid(Scripts.commands())).as("commits a script makes that leave who makes them to Git").isEmpty();
    }

    @Test
    void aCommitIsToldWhoMakesItByItsOwnWords() {
        assertThat(unsaid(Scripts.commands(Path.of("a.sh"), List.of(
                "GIT_AUTHOR_NAME=x GIT_AUTHOR_EMAIL=x GIT_COMMITTER_NAME=x GIT_COMMITTER_EMAIL=x \\",
                "    git_alone -- commit -m first && git_alone -- commit -m second",
                "GIT_AUTHOR_NAME=x GIT_AUTHOR_EMAIL=x GIT_COMMITTER_NAME=x GIT_COMMITTER_EMAIL=x \\",
                "    tree=\"$(git_alone -- commit-tree t)\""))))
                .hasSize(2);
    }

    /** Where each part that commits, and does not say who makes it, is. */
    private static List<String> unsaid(List<Scripts.Command> commands) {
        return commands.stream()
                .flatMap(command -> command.everyPart().stream()
                        .filter(it -> COMMITS.matcher(it.own()).find())
                        .filter(it -> !SAYS.stream().allMatch(it.own()::contains))
                        .map(it -> command.where()))
                .toList();
    }
}
