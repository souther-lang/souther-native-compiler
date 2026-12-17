package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A check that reads the repository's own files names a file by {@link Repository#nameOf}, and asks
 * a file's own name only what kind of file it is: how it ends, how it starts, what shape it has.
 *
 * <p>The repository holds files of one name in different directories: sources of different
 * packages and modules, a script of {@code scripts/} and one of an action's. A check that named one
 * by its file name exempted, chose or counted every file of that name. What reads the repository's
 * own files is anything given a place {@link Repository} names, its test sources or its own files,
 * and the scripts {@link Scripts} reads.
 */
class ACheckOfTheRepositorysFilesNamesAFileByItsPathTest {

    private static final Pattern READS_THE_REPOSITORY = Pattern.compile(
            "Repository\\.(?:file|testSources|ownFiles|root)\\("
                    + "|Scripts\\.(?:commands|shell)\\(\\)");

    /** A file's own name asked what kind of file it is, which is all it can answer. */
    private static final Pattern ITS_KIND = Pattern.compile(
            "getFileName\\(\\)\\.toString\\(\\)\\.(?:endsWith|startsWith|matches)\\(");

    /**
     * A line, of a file as the repository names it, written as it is, that asks a file's own name
     * because what it asks is that name and not which file it is, and why.
     */
    private record FileName(String file, String line, String why) {

        boolean is(String file, String line) {
            return this.file.equals(file) && this.line.equals(line);
        }
    }

    private static final String HERE = "compiler/src/test/java/souther/nativecode/";

    private static final String PHP = "bindings/php/generator/src/test/java/souther/bindings/php/";

    /**
     * Where a file's own name is the question. Each is one line as written, so a change to the line
     * is asked again.
     */
    private static final List<FileName> ITS_NAME_IS_ASKED = List.of(
            new FileName(HERE + "Workflow.java",
                    "all.add(named(workflow.getFileName().toString()));",
                    "GitHub reads a workflow only directly in .github/workflows, where its file name is its name"),
            new FileName(HERE + "NoWaitEndsAfterACountOfTriesTest.java",
                    "return path.getFileName().toString();",
                    "a command names a script it runs by its file name, so every script of the name is taken to wait"),
            new FileName(HERE + "EveryDocumentNamesWhatIsThereTest.java",
                    "for (String file : files.map(it -> it.getFileName().toString())",
                    "a type's simple name is its file's name in its package's directory, and two packages"
                            + " defining one are refused there"),
            new FileName(HERE + "EveryDocumentNamesWhatIsThereTest.java",
                    "String name = file.getFileName().toString().replace(\".java\", \"\");",
                    "the class a source in a package's directory defines"),
            new FileName(HERE + "EveryDocumentNamesWhatIsThereTest.java",
                    "return source.getParent().getFileName() + \".\" + source.getFileName();",
                    "a package's name is its directories'"),
            new FileName(HERE + "EveryStatementOfTheGenerationIsTheLedgersLastTest.java",
                    "last = records.map(record -> RECORD.matcher(record.getFileName().toString()))",
                    "a record in the one directory of the ledger is named for its generation"),
            new FileName(HERE + "EveryRustCacheIsKeptUnderWhatDecidesTheBuildTest.java",
                    "return SKIPPED.contains(directory.getFileName().toString())",
                    "a directory a build writes is one of that name wherever it is"),
            new FileName(HERE + "EveryRustCacheIsKeptUnderWhatDecidesTheBuildTest.java",
                    "if (file.getFileName().toString().equals(\"Cargo.toml\")) {",
                    "every Cargo.toml is a crate's manifest wherever it is"),
            new FileName(HERE + "AHostCallsALibraryThroughItsHeaderTest.java",
                    ".contains(\"#include \\\"\" + library.declarations().getFileName() + \"\\\"\");",
                    "a header beside the library is included by its file name, as C reads it"),
            new FileName(PHP + "APhpBindingIsWrittenFromTheManifestTest.java",
                    "assertThat(beside.map(it -> it.getFileName().toString()))",
                    "what a generator wrote into one directory of a test's own, by the names it wrote"),
            new FileName(PHP + "APhpBindingLoadsOnlyTheSurfaceItWasGeneratedFromTest.java",
                    "Path copy = into.resolve(\"copy\" + library.getFileName());",
                    "a library copied into a test's own directory keeps its file name"),
            new FileName(PHP + "APhpHostCallsALibraryThroughItsBindingTest.java",
                    "Path again = into.resolve(\"again\").resolve(library.library().getFileName());",
                    "a library copied into a test's own directory keeps its file name"),
            new FileName(PHP + "TheRuntimesSurfaceMovesWithItsProtocolTest.java",
                    "String name = record.getFileName().toString();",
                    "a record in the one directory of the runtime's records is named for its protocol"));

    private static final String THIS = HERE + "ACheckOfTheRepositorysFilesNamesAFileByItsPathTest.java";

    @Test
    void aCheckOfTheRepositorysFilesNamesAFileByItsPath() throws IOException {
        List<String> found = new ArrayList<>();
        List<FileName> asked = new ArrayList<>();
        for (Path tests : Repository.testSources()) {
            try (Stream<Path> sources = Files.walk(tests)) {
                for (Path source : sources.filter(it -> it.toString().endsWith(".java")).toList()) {
                    String text = read(source);
                    String file = Repository.nameOf(source);
                    if (!READS_THE_REPOSITORY.matcher(text).find() || file.equals(THIS)) {
                        continue;
                    }
                    List<String> lines = text.lines().toList();
                    for (int at = 0; at < lines.size(); at++) {
                        String line = lines.get(at).strip();
                        if (!line.contains("getFileName()")
                                || !ITS_KIND.matcher(line).replaceAll("").contains("getFileName()")) {
                            continue;
                        }
                        List<FileName> why = ITS_NAME_IS_ASKED.stream().filter(it -> it.is(file, line)).toList();
                        if (why.isEmpty()) {
                            found.add(file + ":" + (at + 1) + ": " + line);
                        }
                        asked.addAll(why);
                    }
                }
            }
        }
        assertThat(found).as("a file of the repository named by its file name, which others share:"
                + " ask Repository.nameOf").isEmpty();
        // Also what says the scan reaches the checks it is about: every line listed is one it read.
        assertThat(Set.copyOf(asked)).as("a line said to ask a file's own name is no longer written so")
                .isEqualTo(Set.copyOf(ITS_NAME_IS_ASKED));
    }

    private static String read(Path source) {
        try {
            return Files.readString(source, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
