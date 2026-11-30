package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A commit a script makes says who makes it. Git that is not told guesses a name from the machine,
 * which it can on one runner and cannot on another, so a script that left it to Git passed on macOS
 * and failed on Ubuntu; and a commit published to a mirror is to be made of what it publishes, not
 * of whoever ran the script. So every {@code git commit} and {@code git commit-tree} in a script is
 * a command that names its author and its committer, by name and by address, itself: read as one
 * command across the lines a trailing backslash joins.
 */
class EveryCommitAScriptMakesSaysWhoMakesItTest {

    private static final Pattern COMMITS =
            Pattern.compile("(?:^|[\\s;&|(])git(?:\\s+-[cC]\\s+\\S+)*\\s+commit(?:-tree)?(?:\\s|$)");

    private static final List<String> SAYS = List.of(
            "GIT_AUTHOR_NAME=", "GIT_AUTHOR_EMAIL=", "GIT_COMMITTER_NAME=", "GIT_COMMITTER_EMAIL=");

    @Test
    void everyCommitAScriptMakesNamesItsAuthorAndItsCommitter() throws IOException {
        List<String> unsaid = new ArrayList<>();
        try (Stream<Path> scripts = Files.list(Repository.file("scripts"))) {
            for (Path script : scripts.filter(Files::isRegularFile).sorted().toList()) {
                List<String> lines = Files.readAllLines(script, StandardCharsets.UTF_8);
                StringBuilder command = new StringBuilder();
                int from = 0;
                for (int at = 0; at < lines.size(); at++) {
                    String line = lines.get(at);
                    if (command.isEmpty()) {
                        from = at;
                        if (line.strip().startsWith("#")) {
                            continue;
                        }
                    }
                    if (line.endsWith("\\")) {
                        command.append(line, 0, line.length() - 1).append(' ');
                        continue;
                    }
                    command.append(line);
                    String whole = command.toString();
                    command.setLength(0);
                    if (COMMITS.matcher(whole).find() && !SAYS.stream().allMatch(whole::contains)) {
                        unsaid.add(script.getFileName() + ":" + (from + 1) + ": " + whole.strip());
                    }
                }
            }
        }
        assertThat(unsaid).as("commits a script makes that leave who makes them to Git").isEmpty();
    }
}
