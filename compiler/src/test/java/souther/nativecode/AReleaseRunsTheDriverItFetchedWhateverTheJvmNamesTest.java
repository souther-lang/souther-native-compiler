package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.Ran;
import souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.Served;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.MONEY;
import static souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.VERSION;
import static souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.bundle;
import static souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.bundleAt;
import static souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.bytes;
import static souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.fetching;
import static souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.kept;
import static souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.keptBundle;
import static souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.releasedWith;
import static souther.nativecode.TheCommandFetchesWhatItNeedsOnFirstUseTest.run;

/**
 * A release runs the driver it fetched and checked, whatever the JVM it runs in names, and leaves
 * nothing of a jar in the temporary directory: a property naming a driver, a driver where a clone
 * keeps one, and no driver named at all are each put to it, and what {@code --fetch} leaves behind
 * is read.
 *
 * <p>Alone, since each sets or clears the property naming a driver, which every build beside it
 * reads, or reads the temporary directory, where any command that loads a generator's jar leaves
 * copies while it runs. The rest of what a release fetches is asked beside the other classes, by
 * {@link TheCommandFetchesWhatItNeedsOnFirstUseTest}, whose server this one serves through.
 */
@BuildsInTheTest("what the command and the driver it runs do")
@Isolated
class AReleaseRunsTheDriverItFetchedWhateverTheJvmNamesTest {

    /**
     * The generator's jar the server here hands out, declared here as well so that it is built
     * where this class runs alone.
     */
    private static final Fixture<?> GENERATOR_JAR = TheCommandFetchesWhatItNeedsOnFirstUseTest.JAR_BYTES;

    /**
     * A released compiler is run in the middle of somebody's project, and an executable that the
     * project has where a clone keeps its driver is not the driver: it is code the compiler holds no
     * checksum for. The driver is the one named, or the one fetched and checked.
     */
    @Test
    void aDriverInTheDirectoryTheCommandRunsInIsNotTheOneItRuns(@TempDir Path into) throws Exception {
        String named = System.getProperty(NativeCompiler.DRIVER_PROPERTY);
        Path decoy = Path.of("native", "target", "debug", "souther-native-driver");
        try (Served served = new Served()) {
            byte[] bundle = bundle(Map.of(NativeBundle.DRIVER, "#!/bin/sh\n",
                    NativeBundle.ARCHIVE, "archive", NativeBundle.REQUIREMENTS, "-lm\n"));
            Fetching fetching = releasedWith(served, into, bundle);
            served.files.put(bundleAt(), bundle);
            Files.createDirectories(decoy.getParent());
            Files.writeString(decoy, "#!/bin/sh\nexit 0\n");
            assertThat(decoy.toFile().setExecutable(true)).isTrue();
            System.clearProperty(NativeCompiler.DRIVER_PROPERTY);
            try {
                assertThat(System.getProperty(NativeCompiler.DRIVER_PROPERTY))
                        .as("nothing names a driver").isNull();

                Ran ran = run(fetching, "--fetch");

                assertThat(ran.printed()).doesNotContain("this build's own")
                        .contains("the driver " + into.resolve("cache/native"));
                assertThat(served.asked).containsEntry(bundleAt(), 1);
            } finally {
                if (named != null) {
                    System.setProperty(NativeCompiler.DRIVER_PROPERTY, named);
                }
                Files.deleteIfExists(decoy);
                for (Path directory = decoy.getParent(); directory != null; directory = directory.getParent()) {
                    Files.deleteIfExists(directory);
                }
            }
        }
    }


    @Test
    void noDriverNamedIsARefusalThatSaysWhereOneIsNamed() throws Exception {
        String named = System.getProperty(NativeCompiler.DRIVER_PROPERTY);
        System.clearProperty(NativeCompiler.DRIVER_PROPERTY);
        try {
            assertThatThrownBy(() -> NativeCompiler.driven("{}")).isInstanceOf(IOException.class)
                    .hasMessageContaining(NativeCompiler.DRIVER_PROPERTY);
        } finally {
            if (named != null) {
                System.setProperty(NativeCompiler.DRIVER_PROPERTY, named);
            }
        }
    }


    /**
     * {@code --fetch} prepares the cache and nothing that runs: it keeps the bundle and the jars, and
     * leaves no copy of a jar in the temporary directory and no driver unpacked, since nothing would
     * own them.
     */
    @Test
    void fetchKeepsWhatIsFetchedAndMakesNothingToRun(@TempDir Path into) throws Exception {
        String named = System.getProperty(NativeCompiler.DRIVER_PROPERTY);
        try (Served served = new Served()) {
            Map<String, String> checksums = new java.util.HashMap<>(served.serveGenerator());
            for (String id : List.of("rust", "go")) {
                byte[] jar = bytes("a jar of " + id);
                served.files.put("/maven/org/souther-lang/souther-binding-" + id + "/" + VERSION
                        + "/souther-binding-" + id + "-" + VERSION + ".jar", jar);
                checksums.put(ReleaseChecksums.generator(id), Fetching.sha256(jar));
            }
            Path temporary = Path.of(System.getProperty("java.io.tmpdir"));
            List<Path> before = copies(temporary);
            System.clearProperty(NativeCompiler.DRIVER_PROPERTY);

            Ran ran = run(fetching(served, into.resolve("cache"), VERSION, checksums), "--fetch");

            assertThat(ran.ended()).as(ran.said()).isZero();
            assertThat(ran.printed()).contains("the driver " + keptBundle(into))
                    .contains(kept(into, "php", checksums.get(ReleaseChecksums.generator("php")))
                            .toString());
            assertThat(copies(temporary)).as("no copy of a jar").isEqualTo(before);
            assertThat(into.resolve("cache/run")).as("no driver unpacked").doesNotExist();
        } finally {
            if (named != null) {
                System.setProperty(NativeCompiler.DRIVER_PROPERTY, named);
            }
        }
    }


    /**
     * A release runs the driver of its own release and reads no property naming another, as it runs
     * only the generators its checksums name: a program built by a release with a driver named beside
     * it is built by the one it fetched and checked, and the one named never runs.
     *
     * <p>Which driver ran is the question, and not what a driver makes of the program, so the one
     * fetched answers words of its own for the object: the object holding them is the one it wrote.
     */
    @Test
    void aReleaseRunsItsOwnDriverWhateverIsNamed(@TempDir Path into) throws Exception {
        String named = System.getProperty(NativeCompiler.DRIVER_PROPERTY);
        Path decoy = into.resolve("decoy");
        Path ran = into.resolve("the decoy ran");
        Files.writeString(decoy, "#!/bin/sh\ntouch '" + ran + "'\nexit 1\n");
        assertThat(decoy.toFile().setExecutable(true)).isTrue();
        try (Served served = new Served()) {
            byte[] bundle = bundle(Map.of(NativeBundle.DRIVER,
                    "#!/bin/sh\ncat > /dev/null\nprintf 'written by the fetched driver'\n",
                    NativeBundle.ARCHIVE, "archive", NativeBundle.REQUIREMENTS, "-lm\n"));
            Fetching fetching = releasedWith(served, into, bundle);
            served.files.put(bundleAt(), bundle);
            Path model = Files.createDirectories(into.resolve("model"));
            Files.writeString(model.resolve("money.sou"), MONEY, StandardCharsets.UTF_8);
            System.setProperty(NativeCompiler.DRIVER_PROPERTY, decoy.toString());

            Ran object = run(fetching, "-o", into.resolve("money.o").toString(), model.toString());

            assertThat(object.ended()).as(object.said()).isZero();
            assertThat(into.resolve("money.o")).hasContent("written by the fetched driver");
            assertThat(ran).as("the driver named beside a release").doesNotExist();
            assertThat(served.asked).containsEntry(bundleAt(), 1);
        } finally {
            if (named == null) {
                System.clearProperty(NativeCompiler.DRIVER_PROPERTY);
            } else {
                System.setProperty(NativeCompiler.DRIVER_PROPERTY, named);
            }
        }
    }

    private static List<Path> copies(Path temporary) throws IOException {
        try (Stream<Path> held = Files.list(temporary)) {
            return held.filter(it -> it.getFileName().toString().startsWith("souther-generator-"))
                    .sorted().toList();
        }
    }
}
