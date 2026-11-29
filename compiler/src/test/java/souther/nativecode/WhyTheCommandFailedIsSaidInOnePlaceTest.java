package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A throwable becomes what the command says in one place ({@link Said}), which knows that what
 * this project throws carries a sentence and what anything else throws may carry a path, a
 * number, or nothing. Taken as its message where it is caught, a file that is not there is said as
 * its path twice and a connection refused as nothing at all.
 */
class WhyTheCommandFailedIsSaidInOnePlaceTest {

    @Test
    void whatThisProjectThrewIsSaidAsTheSentenceItCarries() {
        assertThat(Said.why(new NotFetched("the driver is not kept, and this is offline")))
                .isEqualTo("the driver is not kept, and this is offline");
        assertThat(Said.why(new IOException("no driver is named")))
                .as("a type of the JDK's, made here with a sentence")
                .isEqualTo("no driver is named");
    }

    @Test
    void whatAnythingElseThrewIsSaidAsWhatItIsAndEverythingThatCausedIt() {
        Throwable missing = thrownBy(() -> Files.readAllBytes(Path.of("no", "such", "file")));

        assertThat(missing).isInstanceOf(NoSuchFileException.class);
        assertThat(missing.getMessage()).as("the message alone, which is the path")
                .isEqualTo(Path.of("no", "such", "file").toString());
        assertThat(Said.why(missing))
                .isEqualTo(NoSuchFileException.class.getName() + ": " + missing.getMessage());
    }

    /**
     * No message is taken from a throwable anywhere else in the command's code. The few that are
     * each take a sentence this project wrote off a throwable it made itself, and are named here.
     */
    @Test
    void noMessageIsTakenFromAThrowableAnywhereElse() throws IOException {
        Path sources = Repository.file("compiler", "src", "main", "java");
        Set<String> taking = new TreeSet<>();
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : files.filter(it -> it.toString().endsWith(".java")).toList()) {
                if (Files.readString(file, StandardCharsets.UTF_8).contains(".getMessage()")) {
                    taking.add(file.getFileName().toString());
                }
            }
        }

        assertThat(taking).containsExactly(
                // What could not be let go of, which Holding made with its own sentence.
                "Holding.java",
                // A pattern's machine refused by the library that makes it, in that library's words.
                "PatternImages.java",
                // A compile error with no diagnostic, which carries Souther's own sentence.
                "Refusal.java",
                // A build tool's own main, which throws what it caught on.
                "ReleaseChecksums.java",
                "Said.java");
    }

    private interface Throwing {
        void run() throws Exception;
    }

    private static Throwable thrownBy(Throwing throwing) {
        try {
            throwing.run();
        } catch (Exception thrown) {
            return thrown;
        }
        throw new AssertionError("nothing was thrown");
    }
}
