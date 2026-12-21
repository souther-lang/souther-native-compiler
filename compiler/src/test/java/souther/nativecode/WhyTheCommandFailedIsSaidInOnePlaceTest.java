package souther.nativecode;

import souther.compiler.command.Why;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A throwable becomes what the command says in one place, Souther's {@link Why}, which knows that
 * what this project throws carries a sentence and what anything else throws may carry a path, a
 * number, or nothing, and says what was suppressed beside it. Taken as its message where it is
 * caught, a file that is not there is said as its path twice, a connection refused as nothing at
 * all, and what went wrong letting go of something not at all.
 */
class WhyTheCommandFailedIsSaidInOnePlaceTest {

    /**
     * No message is taken from a throwable anywhere in the command's code, and nothing walks what
     * one carries. The few that take a message each take a sentence this project wrote off a
     * throwable it made itself, and are named here.
     */
    @Test
    void noThrowableIsReadAnywhereElse() throws IOException {
        Set<String> taking = new TreeSet<>();
        Set<String> walking = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Repository.file("compiler", "src", "main", "java"))) {
            for (Path file : files.filter(it -> it.toString().endsWith(".java")).toList()) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                if (text.contains(".getMessage()")) {
                    taking.add(Repository.nameOf(file));
                }
                if (text.contains(".getCause()") || text.contains(".getSuppressed()")) {
                    walking.add(Repository.nameOf(file));
                }
            }
        }

        assertThat(taking).containsExactly(
                // A compile error with no diagnostic, which carries Souther's own sentence.
                "compiler/src/main/java/souther/nativecode/Refusal.java",
                // A build tool's own main, which throws what it caught on.
                "compiler/src/main/java/souther/nativecode/ReleaseChecksums.java",
                // A pattern's machine refused by the library that makes it, in that library's words.
                "compiler/src/main/java/souther/nativecode/transport/PatternImages.java");
        assertThat(walking).as("what is said of a throwable is said by Why").containsExactly(
                // What a generator's constructor threw, out of the lookup's wrapper that says
                // nothing more, which is what is said as the generator's.
                "compiler/src/main/java/souther/nativecode/GeneratorFailed.java");
    }
}
