package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The backend is run by the souther command line in that command line's JVM, in the environment
 * the command line hands it, so what it reads of a process it reads there: its streams, its
 * directory, its variables and its properties. A read of the JVM's own is the command line's
 * process answering for a run that was given another.
 *
 * <p>Two things are read past it, and each says why where it is written: which machine this is,
 * which is where a driver is started and no run's to say, and the process of a caller that is not
 * the command, which {@link NativeCompiler} offers a build of its own and has no environment
 * from. Everything else is found by reading the sources, so that the next one written is seen
 * here and not by whoever is run in an environment that is not the process's.
 */
class TheBackendReadsItsProcessThroughItsEnvironmentAloneTest {

    private static final Pattern PAST_THE_ENVIRONMENT =
            Pattern.compile("\\bSystem\\.\\w+|\\bofThisProcess\\b");

    @Test
    void nothingButTheMachineAndALibraryCallersOwnProcessIsReadPastTheEnvironment()
            throws IOException {
        Path sources = Repository.file("compiler", "src", "main", "java");
        Set<String> read = new TreeSet<>();
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : files.filter(it -> it.toString().endsWith(".java")).toList()) {
                Matcher found = PAST_THE_ENVIRONMENT
                        .matcher(Files.readString(file, StandardCharsets.UTF_8));
                while (found.find()) {
                    read.add(file.getFileName() + " " + found.group());
                }
            }
        }

        assertThat(read).containsExactly(
                "NativeBundle.java System.getProperty",
                "NativeCompiler.java ofThisProcess");
    }
}
