package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a script makes of Git objects, a checkout, an archive, a commit, a blob, an index, a tree or a
 * repository, is the objects', and nothing of whoever runs the script. A variable of theirs
 * (GIT_CONFIG_COUNT setting core.autocrlf), their configuration, their attributes or their templates
 * would make a checkout end its lines otherwise, an archive hold other bytes, or a commit another
 * encoding, while Git says the working tree is clean. So each command that makes such a thing runs
 * by {@code git_alone} (scripts/git-alone.sh), which gives Git nothing of the environment but what it
 * names, and never by Git as the script was run.
 */
class EveryCommandThatMakesOfObjectsRunsGitAloneTest {

    private static final Pattern MAKES = Pattern.compile(
            "(?:^|[\\s;&|(\"])git(?:\\s+-[cC]\\s+\\S+)*\\s+"
                    + "(?:init|checkout|archive|commit|commit-tree|hash-object|update-index|read-tree|write-tree|mktree)\\b");

    @Test
    void everyCommandThatMakesOfObjectsRunsGitAlone() {
        List<String> told = Scripts.commands().stream()
                .filter(it -> !Repository.nameOf(it.script()).equals("scripts/git-alone.sh"))
                .filter(it -> MAKES.matcher(it.code()).find())
                .map(Scripts.Command::where)
                .toList();
        assertThat(told).as("commands making something of objects with Git as the script was run").isEmpty();
    }
}
