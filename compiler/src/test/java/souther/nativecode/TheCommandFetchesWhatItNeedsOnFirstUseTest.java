package souther.nativecode;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A released compiler fetches what it does not have when a command first needs it, and only that:
 * the generator of a binding that was asked for, at this compiler's own version, and the driver for
 * this platform. What it fetched is kept, so the next command fetches nothing, and it fetches
 * nothing where it is told not to.
 *
 * <p>A jar and a bundle are held to the checksum this compiler was released with, and to nothing
 * that what serves them says of itself: an asset of a GitHub release can be replaced, and a Maven
 * repository can be a mirror. A bundle holds three files and no others. What does not match, or is
 * not what it is to be, is refused and not kept.
 *
 * <p>Read over HTTP from a server of the test's own, so that what is asked and what is kept are
 * what a real fetch would do.
 *
 * <p>Beside the other classes: a run is handed what it reads of a process, a property naming a
 * driver, the directory it runs in and the temporary directory among it, so nothing here changes
 * what another class reads.
 */
class TheCommandFetchesWhatItNeedsOnFirstUseTest {

    private static final String VERSION = "1.2.3";
    private static final String JAR = "/maven/org/souther-lang/souther-binding-php/" + VERSION
            + "/souther-binding-php-" + VERSION + ".jar";

    private static final String MONEY = """
            module shop.money exposing ( Money )

            data Money = Int
                invariant notNegative = value >= 0
            """;

    /** A server holding files by path, and counting what was asked of it. */
    private static final class Served implements AutoCloseable {
        final Map<String, byte[]> files = new ConcurrentHashMap<>();
        final Map<String, Integer> asked = new ConcurrentHashMap<>();
        private final HttpServer server;

        Served() throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                asked.merge(path, 1, Integer::sum);
                byte[] body = files.get(path);
                if (body == null) {
                    exchange.sendResponseHeaders(404, -1);
                } else {
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
                exchange.close();
            });
            server.start();
        }

        URI at(String path) {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
        }

        /**
         * Serves the generator's jar and a bundle for this platform, and answers the checksums the
         * release carries for them. The bundle holds a driver that drives nothing: what is asked
         * with it is which files are fetched and kept.
         */
        Map<String, String> serveGenerator() throws Exception {
            byte[] jar = JAR_BYTES.get();
            byte[] bundle = bundle(Map.of(NativeBundle.DRIVER, "#!/bin/sh\n",
                    NativeBundle.ARCHIVE, "archive", NativeBundle.REQUIREMENTS, "-lm\n"));
            files.put(JAR, jar);
            files.put(bundleAt(), bundle);
            return Map.of(ReleaseChecksums.generator("php"), Fetching.sha256(jar),
                    ReleaseChecksums.bundle(NativeBundle.platform()), Fetching.sha256(bundle));
        }

        /**
         * Serves everything a release publishes, as this build made it: the generator's jar, and a
         * bundle of the driver with the runtime it links a library with. For the one test that
         * takes a release from nothing kept to a finished library.
         */
        Map<String, String> serveTheReleaseThisBuildMade() throws Exception {
            byte[] jar = JAR_BYTES.get();
            Bundled released = RELEASED.get();
            files.put(JAR, jar);
            files.put(bundleAt(), released.bundle());
            return Map.of(ReleaseChecksums.generator("php"), Fetching.sha256(jar),
                    ReleaseChecksums.bundle(NativeBundle.platform()), released.sha256());
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private record Ran(int ended, String printed, String said) {
    }

    /** What each test unpacked, let go of once it is done. */
    private final Holding held = new Holding();

    @org.junit.jupiter.api.AfterEach
    void letGo() throws IOException {
        held.close();
    }

    /** The driver {@code fetching} unpacks, owned by the test. */
    private Path unpacked(Fetching fetching) throws NotFetched {
        return NativeBundle.unpacked(held, fetching);
    }

    private static Fetching fetching(Served served, Path cache, String version,
                                     Map<String, String> checksums) {
        return new Fetching(cache, false, served.at("/maven"), served.at("/releases"), version,
                version, checksums, Downloads.http());
    }

    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aGeneratorThatIsNotThereIsFetchedOnceAndThenKept(@TempDir Path into) throws Exception {
        try (Served served = new Served()) {
            Map<String, String> checksums = served.serveGenerator();
            Fetching fetching = fetching(served, into.resolve("cache"), VERSION, checksums);

            Ran first = asked(into, "first", fetching);
            Ran second = asked(into, "second", fetching);

            assertThat(reached(first)).as(first.said()).isTrue();
            assertThat(first.said()).contains("fetching " + served.at(JAR));
            assertThat(reached(second)).as(second.said()).isTrue();
            assertThat(second.said()).doesNotContain("fetching");
            assertThat(served.asked).as("the jar is asked for once, and nothing beside")
                    .containsOnlyKeys(JAR).containsEntry(JAR, 1);
            assertThat(kept(into, "php", checksums.get(ReleaseChecksums.generator("php"))))
                    .as("kept under its coordinate and its digest").exists();
        }
    }

    /**
     * A kept jar is hashed again each time it is used: one that no longer matches is never run, and
     * is fetched again, or refused where the command is offline.
     */
    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aKeptJarThatNoLongerMatchesIsFetchedAgainOrRefusedOffline(@TempDir Path into)
            throws Exception {
        try (Served served = new Served()) {
            Map<String, String> checksums = served.serveGenerator();
            Fetching fetching = fetching(served, into.resolve("cache"), VERSION, checksums);
            Path kept = kept(into, "php", checksums.get(ReleaseChecksums.generator("php")));

            Ran first = asked(into, "first", fetching);
            assertThat(reached(first)).as(first.said()).isTrue();
            Files.write(kept, bytes("changed where it was kept"));
            Ran offline = asked(into, "offline", fetching, "--offline");
            Ran again = asked(into, "again", fetching);

            assertThat(offline.ended()).isEqualTo(2);
            assertThat(offline.said()).contains("is not kept, and this is offline")
                    .doesNotContain(FetchedGenerator.ASKED);
            assertThat(reached(again)).as(again.said()).isTrue();
            assertThat(served.asked).containsEntry(JAR, 2);
            assertThat(Fetching.sha256(Files.readAllBytes(kept)))
                    .isEqualTo(checksums.get(ReleaseChecksums.generator("php")));
        }
    }

    /**
     * A jar the release named that provides no generator for the id it was fetched for is not what
     * the catalog said it was: the fetch's refusal, and no generator's failure, since no generator
     * of it was asked anything.
     */
    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aJarThatProvidesNoGeneratorIsTheFetchesRefusalAndNoGeneratorsFailure(@TempDir Path into)
            throws Exception {
        try (Served served = new Served()) {
            byte[] jar = GeneratorJar.providing("php").bytes();
            served.files.put(JAR, jar);
            Map<String, String> checksums =
                    Map.of(ReleaseChecksums.generator("php"), Fetching.sha256(jar));

            Ran ran = build(into, "built", fetching(served, into.resolve("cache"), VERSION, checksums));

            assertThat(ran.ended()).as(ran.said()).isEqualTo(2);
            assertThat(ran.said()).contains("provides 0 generators")
                    .doesNotContain("generator failed");
        }
    }

    /**
     * A repository that serves another jar, and a checksum beside it that agrees, is not believed:
     * what a jar is held to is what the compiler was released with.
     */
    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aJarThatIsNotTheOneTheReleaseNamedIsRefusedWhateverIsServedBesideIt(@TempDir Path into)
            throws Exception {
        try (Served served = new Served()) {
            Map<String, String> checksums = served.serveGenerator();
            byte[] replaced = bytes("another jar");
            served.files.put(JAR, replaced);
            served.files.put(JAR + ".sha256", bytes(Fetching.sha256(replaced)));

            Ran ran = build(into, "built", fetching(served, into.resolve("cache"), VERSION, checksums));

            assertThat(ran.ended()).isEqualTo(2);
            assertThat(ran.said()).contains("does not match the SHA-256 it was named with");
            Path generators = into.resolve("cache/generators");
            assertThat(Files.exists(generators) ? list(generators) : List.<Path>of())
                    .as("nothing is kept").isEmpty();
            assertThat(into.resolve("built/native")).as("no library is built for it").doesNotExist();
        }
    }

    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aReleaseThatCarriesNoChecksumForAGeneratorTakesNoJar(@TempDir Path into) throws Exception {
        try (Served served = new Served()) {
            served.serveGenerator();

            Ran ran = build(into, "built", fetching(served, into.resolve("cache"), VERSION, Map.of()));

            assertThat(ran.ended()).isEqualTo(2);
            assertThat(ran.said()).contains("no checksum for the PHP generator");
            assertThat(served.asked).isEmpty();
        }
    }

    @Test
    @BuildsInTheTest("what the command does as it is run")
    void nothingIsFetchedWhereTheCommandIsOffline(@TempDir Path into) throws Exception {
        try (Served served = new Served()) {
            Map<String, String> checksums = served.serveGenerator();
            Fetching fetching = fetching(served, into.resolve("cache"), VERSION, checksums);

            Ran nothingKept = asked(into, "a", fetching, "--offline");
            Ran fetched = asked(into, "b", fetching);
            Ran kept = asked(into, "c", fetching, "--offline");

            assertThat(nothingKept.ended()).isEqualTo(2);
            assertThat(nothingKept.said()).contains("offline")
                    .contains("org.souther-lang:souther-binding-php:" + VERSION)
                    .doesNotContain(FetchedGenerator.ASKED);
            assertThat(served.asked).as("offline asked for nothing, and the fetch once")
                    .containsOnlyKeys(JAR).containsEntry(JAR, 1);
            assertThat(reached(fetched)).as(fetched.said()).isTrue();
            assertThat(reached(kept)).as(kept.said()).isTrue();
        }
    }

    @Test
    @BuildsInTheTest("what the command does as it is run")
    void nothingIsFetchedFromABuildThatIsNotARelease(@TempDir Path into) throws Exception {
        try (Served served = new Served()) {
            Map<String, String> checksums = served.serveGenerator();

            for (String version : new String[] {null, "1.2.3-SNAPSHOT"}) {
                Ran ran = build(into, "v" + version, fetching(served, into.resolve("cache"), version,
                        checksums));

                assertThat(ran.ended()).isEqualTo(2);
                assertThat(ran.said()).contains("not a release");
            }
            assertThat(served.asked).isEmpty();
        }
    }

    @Test
    @BuildsInTheTest("what the command does as it is run")
    void fetchWritesNothingButFetchesWhatIsMissing(@TempDir Path into) throws Exception {
        try (Served served = new Served()) {
            Map<String, String> checksums = new java.util.HashMap<>(served.serveGenerator());
            byte[] rust = bytes("a jar");
            String rustJar = "/maven/org/souther-lang/souther-binding-rust/" + VERSION
                    + "/souther-binding-rust-" + VERSION + ".jar";
            served.files.put(rustJar, rust);
            checksums.put(ReleaseChecksums.generator("rust"), Fetching.sha256(rust));
            byte[] go = bytes("a jar of Go");
            served.files.put("/maven/org/souther-lang/souther-binding-go/" + VERSION
                    + "/souther-binding-go-" + VERSION + ".jar", go);
            checksums.put(ReleaseChecksums.generator("go"), Fetching.sha256(go));

            Ran ran = run(fetching(served, into.resolve("cache"), VERSION, checksums), "--fetch");

            assertThat(ran.ended()).as(ran.said()).isZero();
            assertThat(ran.printed()).as("a release keeps its own driver, whatever is named")
                    .contains("the driver " + keptBundle(into)).doesNotContain("this build's own")
                    .contains("the PHP generator").contains("the Rust generator")
                    .contains("the Go generator");
            for (String id : List.of("php", "rust", "go")) {
                assertThat(kept(into, id, checksums.get(ReleaseChecksums.generator(id)))).exists();
            }
        }
    }

    @Test
    void fetchIsACommandOfItsOwn() throws Exception {
        for (String[] command : new String[][] {{"--fetch", "--offline"}, {"--fetch", "m.sou"},
                {"--fetch", "--library", "out"}, {"--fetch", "-o", "a.o"}}) {
            assertThatThrownBy(() -> ThisProcess.read(command)).isInstanceOf(Main.NotACommand.class);
        }
    }

    @Test
    void theDriverIsFetchedOnceForThisPlatformAndKept(@TempDir Path into) throws Exception {
        try (Served served = new Served()) {
            byte[] bundle = bundle(Map.of(NativeBundle.DRIVER, "#!/bin/sh\n",
                    NativeBundle.ARCHIVE, "archive", NativeBundle.REQUIREMENTS, "-lm\n"));
            Fetching fetching = releasedWith(served, into, bundle);
            served.files.put(bundleAt(), bundle);

            Path driver = unpacked(fetching);
            Path again = unpacked(fetching);

            assertThat(driver).isExecutable().hasFileName(NativeBundle.DRIVER);
            assertThat(driver.resolveSibling(NativeBundle.ARCHIVE)).hasContent("archive");
            assertThat(driver.resolveSibling(NativeBundle.REQUIREMENTS)).hasContent("-lm\n");
            assertThat(served.asked).containsEntry(bundleAt(), 1);
            assertThat(keptBundle(into)).as("what is kept is the bundle as it was fetched")
                    .hasBinaryContent(bundle);
            assertThat(again).as("each is unpacked where only its own use runs it")
                    .isNotEqualTo(driver).hasContent("#!/bin/sh\n");
        }
    }

    /**
     * What runs is unpacked from the bytes just held to the checksum, into a directory of this
     * use's own, and never the kept file: a driver changed after one use is not what the next runs.
     * A kept bundle that no longer matches is not kept: refused offline, and fetched again.
     */
    @Test
    void whatRunsIsUnpackedFromWhatWasHashedAndAChangedBundleIsFetchedAgain(@TempDir Path into)
            throws Exception {
        try (Served served = new Served()) {
            byte[] bundle = bundle(Map.of(NativeBundle.DRIVER, "#!/bin/sh\n",
                    NativeBundle.ARCHIVE, "archive", NativeBundle.REQUIREMENTS, "-lm\n"));
            Fetching fetching = releasedWith(served, into, bundle);
            served.files.put(bundleAt(), bundle);

            Path driver = unpacked(fetching);
            Files.writeString(driver, "#!/bin/sh\necho replaced\n");
            Path next = unpacked(fetching.withOffline(true));
            assertThat(next).hasContent("#!/bin/sh\n").isExecutable();
            assertThat(served.asked).containsEntry(bundleAt(), 1);

            Files.write(keptBundle(into), bytes("not the bundle"));
            assertThatThrownBy(() -> unpacked(fetching.withOffline(true)))
                    .isInstanceOf(NotFetched.class).hasMessageContaining("offline");
            assertThat(keptBundle(into)).as("one that does not match is not kept").doesNotExist();
            assertThat(unpacked(fetching)).hasContent("#!/bin/sh\n");
            assertThat(served.asked).containsEntry(bundleAt(), 2);
        }
    }

    @Test
    void aBundleThatIsNotTheOneTheReleaseNamedIsRefusedAndNotKept(@TempDir Path into)
            throws Exception {
        try (Served served = new Served()) {
            byte[] named = bundle(Map.of(NativeBundle.DRIVER, "one", NativeBundle.ARCHIVE, "a",
                    NativeBundle.REQUIREMENTS, "r"));
            byte[] replaced = bundle(Map.of(NativeBundle.DRIVER, "another", NativeBundle.ARCHIVE, "a",
                    NativeBundle.REQUIREMENTS, "r"));
            Fetching fetching = releasedWith(served, into, named);
            served.files.put(bundleAt(), replaced);

            assertThatThrownBy(() -> unpacked(fetching)).isInstanceOf(NotFetched.class)
                    .hasMessageContaining("does not match the checksum");
            assertThat(nothingKept(into)).isTrue();
        }
    }

    @Test
    void aBundleHoldsTheThreeFilesAndNoOtherOrMoreThanOnce(@TempDir Path into) throws Exception {
        Map<String, Map<String, byte[]>> refused = new LinkedHashMap<>();
        Map<String, byte[]> all = new LinkedHashMap<>();
        all.put(NativeBundle.DRIVER, bytes("d"));
        all.put(NativeBundle.ARCHIVE, bytes("a"));
        all.put(NativeBundle.REQUIREMENTS, bytes("r"));
        Map<String, byte[]> escaping = new LinkedHashMap<>(all);
        escaping.put("../escaped", bytes("outside"));
        refused.put("a path out of its directory", escaping);
        Map<String, byte[]> extra = new LinkedHashMap<>(all);
        extra.put("extra", bytes("x"));
        refused.put("a file it is not to hold", extra);
        Map<String, byte[]> missing = new LinkedHashMap<>(all);
        missing.remove(NativeBundle.REQUIREMENTS);
        refused.put("a file missing", missing);

        // What the bundle holds is the question, and not how it crossed: each is handed over as
        // its bytes, with no server and no client to start and stop for it.
        for (Map.Entry<String, Map<String, byte[]>> each : refused.entrySet()) {
            byte[] bundle = zip(each.getValue());
            Fetching fetching = new Fetching(into.resolve("cache"), false,
                    URI.create("http://127.0.0.1:9/maven"),
                    URI.create("http://127.0.0.1:9/releases"), VERSION, VERSION,
                    Map.of(ReleaseChecksums.bundle(NativeBundle.platform()),
                            Fetching.sha256(bundle)),
                    address -> bundle);

            assertThatThrownBy(() -> unpacked(fetching)).as(each.getKey())
                    .isInstanceOf(NotFetched.class);
            assertThat(nothingKept(into)).as(each.getKey()).isTrue();
        }
    }

    @Test
    void aReleaseThatCarriesNoChecksumForThePlatformTakesNoBundle(@TempDir Path into)
            throws Exception {
        try (Served served = new Served()) {
            byte[] bundle = bundle(Map.of(NativeBundle.DRIVER, "d", NativeBundle.ARCHIVE, "a",
                    NativeBundle.REQUIREMENTS, "r"));
            served.files.put(bundleAt(), bundle);

            assertThatThrownBy(() -> unpacked(
                    fetching(served, into.resolve("cache"), VERSION, Map.of())))
                    .isInstanceOf(NotFetched.class).hasMessageContaining("no checksum");
            assertThat(served.asked).isEmpty();
        }
    }

    @Test
    void theDriverIsNotFetchedWhereTheCommandIsOffline(@TempDir Path into) throws Exception {
        try (Served served = new Served()) {
            byte[] bundle = bundle(Map.of(NativeBundle.DRIVER, "d", NativeBundle.ARCHIVE, "a",
                    NativeBundle.REQUIREMENTS, "r"));
            Fetching fetching = releasedWith(served, into, bundle).withOffline(true);
            served.files.put(bundleAt(), bundle);

            assertThatThrownBy(() -> unpacked(fetching)).isInstanceOf(NotFetched.class)
                    .hasMessageContaining("offline");
            assertThat(served.asked).isEmpty();
        }
    }

    @Test
    void aPlatformIsNamedAsItsBundleIs() throws Exception {
        assertThat(NativeBundle.platform("Mac OS X", "aarch64")).isEqualTo("macos-aarch64");
        assertThat(NativeBundle.platform("Mac OS X", "x86_64")).isEqualTo("macos-x86_64");
        assertThat(NativeBundle.platform("Linux", "amd64")).isEqualTo("linux-x86_64");
        assertThat(NativeBundle.platform("Linux", "aarch64")).isEqualTo("linux-aarch64");
        assertThatThrownBy(() -> NativeBundle.platform("Windows 11", "amd64"))
                .isInstanceOf(NotFetched.class);
        assertThatThrownBy(() -> NativeBundle.platform("Linux", "riscv64"))
                .isInstanceOf(NotFetched.class);
    }

    /**
     * A directory a use unpacked into is deleted by another use only once its user is gone, which
     * is where its lock can be taken, and never for its age alone: one in use for longer than any
     * age is left, one old and not in use is deleted, and one too young to have been locked is
     * left.
     */
    @Test
    void anUnpackedDriverIsDeletedByAnotherUseOnlyWhereItsUserIsGone(@TempDir Path into)
            throws Exception {
        try (Served served = new Served()) {
            byte[] bundle = bundle(Map.of(NativeBundle.DRIVER, "#!/bin/sh\n",
                    NativeBundle.ARCHIVE, "archive", NativeBundle.REQUIREMENTS, "-lm\n"));
            Fetching fetching = releasedWith(served, into, bundle);
            served.files.put(bundleAt(), bundle);
            java.nio.file.attribute.FileTime longAgo = java.nio.file.attribute.FileTime.from(
                    java.time.Instant.now().minus(java.time.Duration.ofDays(30)));

            Path inUse = unpacked(fetching).getParent();
            Files.setLastModifiedTime(inUse, longAgo);
            Path gone = Files.createDirectories(into.resolve("cache/run/native-gone"));
            Files.writeString(gone.resolve(NativeBundle.LOCK), "");
            Files.writeString(gone.resolve(NativeBundle.DRIVER), "left by a process that ended");
            Files.setLastModifiedTime(gone, longAgo);
            Path young = Files.createDirectories(into.resolve("cache/run/native-young"));
            Path someoneElses = Files.createDirectories(into.resolve("cache/run/user"));
            Files.setLastModifiedTime(someoneElses, longAgo);
            Path elsewhere = Files.createDirectories(into.resolve("elsewhere"));
            Files.setLastModifiedTime(elsewhere, longAgo);
            Path linked = Files.createSymbolicLink(into.resolve("cache/run/native-linked"), elsewhere);

            unpacked(fetching);

            assertThat(inUse.resolve(NativeBundle.DRIVER)).as("in use, however old").exists();
            assertThat(gone).as("old, and no one holds it").doesNotExist();
            assertThat(young).as("too young to have been locked").exists();
            assertThat(someoneElses).as("no directory a use unpacked into").exists();
            assertThat(linked).as("a link, wherever it leads").exists();
            assertThat(elsewhere).as("where a link leads").exists();
        }
    }

    /** Letting go of what unpacked the driver deletes it. */
    @Test
    void anUnpackedDriverIsDeletedWhenItsOwnerLetsGo(@TempDir Path into) throws Exception {
        try (Served served = new Served()) {
            byte[] bundle = bundle(Map.of(NativeBundle.DRIVER, "#!/bin/sh\n",
                    NativeBundle.ARCHIVE, "archive", NativeBundle.REQUIREMENTS, "-lm\n"));
            Fetching fetching = releasedWith(served, into, bundle);
            served.files.put(bundleAt(), bundle);

            Path driver;
            try (Holding owner = new Holding()) {
                driver = NativeBundle.unpacked(owner, fetching);
                assertThat(driver).isExecutable();
            }

            assertThat(driver.getParent()).doesNotExist();
        }
    }

    /**
     * A release is its compiler and the API it was built with, of one version, and a command of one
     * that is not is not made at all: whatever it goes on to do, a program built with a driver
     * named or a binding of someone else's alone, it never reaches a step that could forget to ask.
     * The testkit's release asks for its own release's driver, which a compiler of another refuses.
     */
    @Test
    @BuildsInTheTest("which driver a release fetches, which it refuses to of another")
    void aReleaseIsOneWithItsApiAndTestkitOrIsNotMade(@TempDir Path into) {
        assertThatThrownBy(() -> new Fetching(into.resolve("cache"), false,
                URI.create("http://127.0.0.1:9/maven"), URI.create("http://127.0.0.1:9/releases"),
                VERSION, "1.2.2", Map.of(), Downloads.http()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("souther-bindings-api 1.2.2").hasMessageContaining("of one release");
        assertThatThrownBy(() -> new Fetching(into.resolve("cache"), false,
                URI.create("http://127.0.0.1:9/maven"), URI.create("http://127.0.0.1:9/releases"),
                VERSION, null, Map.of(), Downloads.http()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NativeCompiler.releasedDriver("9.9.9"))
                .isInstanceOf(NotFetched.class).hasMessageContaining("of one release");
    }

    /**
     * A release's first run, from nothing kept to a library and its binding: the generator's jar
     * and the driver's bundle are each fetched once, held to the checksum the release carries, and
     * what is built is built by them. Every other test here stops at the part it asks about; this
     * is the one that holds the parts to working when each hands on to the next.
     */
    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aReleasesFirstRunFetchesWhatItNeedsAndBuildsALibraryAndItsBinding(@TempDir Path into)
            throws Exception {
        try (Served served = new Served()) {
            Fetching fetching = fetching(served, into.resolve("cache"), VERSION,
                    served.serveTheReleaseThisBuildMade());

            Ran first = build(into, "first", fetching);

            assertThat(first.ended()).as(first.said()).isZero();
            assertThat(into.resolve("first/native/souther.json")).isNotEmptyFile();
            assertThat(into.resolve("first/out/fetched.txt"))
                    .hasContent("written by a fetched generator");
            assertThat(served.asked).as("each fetched once, and nothing beside")
                    .containsOnlyKeys(JAR, bundleAt()).containsEntry(JAR, 1)
                    .containsEntry(bundleAt(), 1);
        }
    }

    /** A fetching whose release carries the checksum of {@code bundle} for this platform. */
    private static Fetching releasedWith(Served served, Path into, byte[] bundle) throws Exception {
        return fetching(served, into.resolve("cache"), VERSION,
                Map.of(ReleaseChecksums.bundle(NativeBundle.platform()), Fetching.sha256(bundle)));
    }

    private static String bundleAt() throws Exception {
        return "/releases/v" + VERSION + "/souther-native-" + VERSION + "-" + NativeBundle.platform()
                + ".zip";
    }

    /** Where the bundle of this platform is kept. */
    private static Path keptBundle(Path into) throws Exception {
        return into.resolve("cache/native/" + VERSION + "/souther-native-" + VERSION + "-"
                + NativeBundle.platform() + ".zip");
    }

    /** Whether the cache holds no bundle, nothing half written, and no driver unpacked. */
    private static boolean nothingKept(Path into) throws IOException {
        for (String under : List.of("cache/native", "cache/run")) {
            Path directory = into.resolve(under);
            if (!Files.exists(directory)) {
                continue;
            }
            try (Stream<Path> kept = Files.walk(directory)) {
                if (kept.anyMatch(Files::isRegularFile)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static List<Path> list(Path directory) throws IOException {
        try (Stream<Path> all = Files.list(directory)) {
            return all.toList();
        }
    }

    private static Ran build(Path into, String name, Fetching fetching, String... options)
            throws Exception {
        return bound(into, name, "Acme", fetching, options);
    }

    /**
     * The command as far as the generator it comes to run, and no further: the generator is asked
     * for a namespace it refuses, so the command ends with what it said ({@link #reached}) before
     * a driver is fetched or a library built. For a test that asks which jar the command runs,
     * which is settled by then.
     */
    private static Ran asked(Path into, String name, Fetching fetching, String... options)
            throws Exception {
        return bound(into, name, FetchedGenerator.STOPPING, fetching, options);
    }

    /** Whether {@code ran} came to the served generator, which then ended it. */
    private static boolean reached(Ran ran) {
        return ran.ended() == 2 && ran.said().contains(FetchedGenerator.ASKED);
    }

    private static Ran bound(Path into, String name, String namespace, Fetching fetching,
                             String... options) throws Exception {
        Path model = into.resolve(name + "/model");
        Files.createDirectories(model);
        Files.writeString(model.resolve("money.sou"), MONEY, StandardCharsets.UTF_8);
        String[] command = Stream.concat(Stream.of(options), Stream.of("--library",
                into.resolve(name + "/native").toString(), "--binding", "php",
                into.resolve(name + "/out").toString(), "--binding-option",
                "namespace=" + namespace, model.toString())).toArray(String[]::new);
        return run(fetching, command);
    }

    /** Where the jar of the {@code id} generator of this release, whose digest is {@code sha256}, is kept. */
    private static Path kept(Path into, String id, String sha256) {
        return into.resolve("cache/generators/org/souther-lang/souther-binding-" + id + "/" + VERSION
                + "/" + sha256 + ".jar");
    }

    private static Ran run(Fetching fetching, String... command) {
        return run(fetching, Map.of(), command);
    }

    /**
     * The command, run with {@code handed} among its properties over this process's, a property
     * mapped to null taken away: what a run reads of a process is what it is handed, so a test
     * changes that and not what every class in the JVM reads.
     */
    private static Ran run(Fetching fetching, Map<String, String> handed, String... command) {
        return ran((out, err) -> ThisProcess.writing(out, err, handed), fetching, command);
    }

    private static Ran ran(java.util.function.BiFunction<PrintStream, PrintStream,
            souther.compiler.command.Environment> environment, Fetching fetching,
                           String... command) {
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        int ended = Main.run(List.of(command), environment.apply(
                new PrintStream(printed, true, StandardCharsets.UTF_8),
                new PrintStream(said, true, StandardCharsets.UTF_8)), fetching);
        return new Ran(ended, printed.toString(StandardCharsets.UTF_8),
                said.toString(StandardCharsets.UTF_8));
    }

    /** No driver named among what a run is handed. */
    private static Map<String, String> noDriverNamed() {
        Map<String, String> handed = new java.util.HashMap<>();
        handed.put(NativeCompiler.DRIVER_PROPERTY, null);
        return handed;
    }

    /**
     * A released compiler is run in the middle of somebody's project, and an executable that the
     * project has where a clone keeps its driver is not the driver: it is code the compiler holds
     * no checksum for. The driver is the one named, or the one fetched and checked.
     */
    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aDriverInTheDirectoryTheCommandRunsInIsNotTheOneItRuns(@TempDir Path into)
            throws Exception {
        Path project = Files.createDirectories(into.resolve("project"));
        Path decoy = project.resolve("native/target/debug/souther-native-driver");
        Files.createDirectories(decoy.getParent());
        Files.writeString(decoy, "#!/bin/sh\nexit 0\n");
        assertThat(decoy.toFile().setExecutable(true)).isTrue();
        try (Served served = new Served()) {
            byte[] bundle = bundle(Map.of(NativeBundle.DRIVER, "#!/bin/sh\n",
                    NativeBundle.ARCHIVE, "archive", NativeBundle.REQUIREMENTS, "-lm\n"));
            Fetching fetching = releasedWith(served, into, bundle);
            served.files.put(bundleAt(), bundle);

            Ran ran = ran((out, err) -> ThisProcess.writing(out, err, noDriverNamed(), project),
                    fetching, "--fetch");

            assertThat(ran.printed()).doesNotContain("this build's own")
                    .contains("the driver " + into.resolve("cache/native"));
            assertThat(served.asked).containsEntry(bundleAt(), 1);
        }
    }

    @Test
    @BuildsInTheTest("what the command does as it is run")
    void noDriverNamedIsARefusalThatSaysWhereOneIsNamed() {
        assertThatThrownBy(() -> NativeCompiler.namedDriver(ThisProcess.writing(System.out,
                System.err, noDriverNamed())))
                .isInstanceOf(IOException.class)
                .hasMessageContaining(NativeCompiler.DRIVER_PROPERTY);
    }

    /**
     * {@code --fetch} prepares the cache and nothing that runs: it keeps the bundle and the jars,
     * and leaves no copy of a jar in the temporary directory it is run with and no driver unpacked,
     * since nothing would own them.
     */
    @Test
    @BuildsInTheTest("what the command does as it is run")
    void fetchKeepsWhatIsFetchedAndMakesNothingToRun(@TempDir Path into) throws Exception {
        try (Served served = new Served()) {
            Map<String, String> checksums = new java.util.HashMap<>(served.serveGenerator());
            for (String id : List.of("rust", "go")) {
                byte[] jar = bytes("a jar of " + id);
                served.files.put("/maven/org/souther-lang/souther-binding-" + id + "/" + VERSION
                        + "/souther-binding-" + id + "-" + VERSION + ".jar", jar);
                checksums.put(ReleaseChecksums.generator(id), Fetching.sha256(jar));
            }
            Path temporary = Files.createDirectories(into.resolve("temporary"));
            Map<String, String> handed = noDriverNamed();
            handed.put("java.io.tmpdir", temporary.toString());

            Ran ran = run(fetching(served, into.resolve("cache"), VERSION, checksums), handed,
                    "--fetch");

            assertThat(ran.ended()).as(ran.said()).isZero();
            assertThat(ran.printed()).contains("the driver " + keptBundle(into))
                    .contains(kept(into, "php", checksums.get(ReleaseChecksums.generator("php")))
                            .toString());
            assertThat(temporary).as("no copy of a jar").isEmptyDirectory();
            assertThat(into.resolve("cache/run")).as("no driver unpacked").doesNotExist();
        }
    }

    /**
     * A release runs the driver of its own release and reads no property naming another, as it runs
     * only the generators its checksums name: a program built by a release with a driver named
     * beside it is built by the one it fetched and checked, and the one named never runs.
     *
     * <p>Which driver ran is the question, and not what a driver makes of the program, so the one
     * fetched answers words of its own for the object: the object holding them is the one it wrote.
     */
    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aReleaseRunsItsOwnDriverWhateverIsNamed(@TempDir Path into) throws Exception {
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

            Ran object = run(fetching, Map.of(NativeCompiler.DRIVER_PROPERTY, decoy.toString()),
                    "-o", into.resolve("money.o").toString(), model.toString());

            assertThat(object.ended()).as(object.said()).isZero();
            assertThat(into.resolve("money.o")).hasContent("written by the fetched driver");
            assertThat(ran).as("the driver named beside a release").doesNotExist();
            assertThat(served.asked).containsEntry(bundleAt(), 1);
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] bundle(Map<String, String> files) throws IOException {
        Map<String, byte[]> bytes = new LinkedHashMap<>();
        files.forEach((name, content) -> bytes.put(name, bytes(content)));
        return zip(bytes);
    }

    private static byte[] zip(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            // Nothing asked here turns on how small a bundle is, and packing the runtime's archive
            // down is most of what a test serving one would spend.
            zip.setLevel(Deflater.NO_COMPRESSION);
            for (Map.Entry<String, byte[]> each : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(each.getKey()));
                zip.write(each.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    /**
     * The driver this build made with the runtime this build made beside it, bundled as a release
     * bundles it, for the one test that takes a release from nothing kept to a finished library.
     */
    private static final Fixture<Bundled> RELEASED = Fixture.of(Bundled::released);

    /** A bundle, zipped, and the checksum a release would carry for it. */
    private record Bundled(byte[] bundle, String sha256) {

        static Bundled released() throws IOException {
            Path built = Repository.file("native", "target", "debug");
            Map<String, byte[]> files = new LinkedHashMap<>();
            for (String name : List.of(NativeBundle.DRIVER, NativeBundle.ARCHIVE,
                    NativeBundle.REQUIREMENTS)) {
                files.put(name, Files.readAllBytes(built.resolve(name)));
            }
            byte[] bundle = zip(files);
            return new Bundled(bundle, Fetching.sha256(bundle));
        }
    }

    /** A jar of the generator a test serves, found the way a real one is: through its service file. */
    private static final Fixture<byte[]> JAR_BYTES =
            Fixture.of(() -> GeneratorJar.of("php", FetchedGenerator.class).bytes());
}
