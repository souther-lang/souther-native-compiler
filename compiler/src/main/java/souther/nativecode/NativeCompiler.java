package souther.nativecode;

import souther.compiler.command.Environment;
import souther.compiler.command.Why;
import souther.compiler.io.Place;
import souther.compiler.program.CheckedProgram;
import souther.nativecode.transport.ProgramWriter;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * A checked program as an object file for the machine this runs on.
 *
 * <p>The lowering is not here. This writes the program out, hands it to the driver, and takes back
 * what Cranelift wrote — a process and not a call into a library, because a program crosses once
 * per build and a panic on that side ends that process rather than this one.
 */
public final class NativeCompiler {

    /**
     * Where the driver is in a build that is not a release: the one place such a build looks for it.
     * A clone names the one Cargo built ({@code scripts/souther-native} does, and so do the tests). A
     * release never reads it, and runs the driver of its own release, verified and unpacked for the
     * command, as it runs only the generators its checksums name. A driver is never looked for in the
     * directory the command is run in, which a released compiler is run in the middle of somebody's
     * project, and whose executable it would then run in place of the one it holds a checksum for.
     */
    public static final String DRIVER_PROPERTY = "souther.native.driver";

    /**
     * What the driver answering this means: the program is one the language admits and the backend
     * does not write yet.
     *
     * <p>The driver's own {@code ended} module is the other half of this, and neither compiler
     * checks the two agree. What holds them together is that a program the driver refuses is
     * compiled the whole way through in a test, so the number being wrong is a red test rather
     * than a refusal quietly reported as something else.
     */
    private static final int NOT_LOWERED = 2;

    private NativeCompiler() {
    }

    /** The object holding every behavior the program declares. */
    public static byte[] compile(CheckedProgram program) throws IOException, InterruptedException {
        return driven(ProgramWriter.written(program));
    }

    /**
     * As {@link #compile(CheckedProgram)}, handed to {@code driver} and not to the one
     * {@link #DRIVER_PROPERTY} names: for a caller that chose its driver itself.
     */
    public static byte[] compile(CheckedProgram program, Path driver)
            throws IOException, InterruptedException {
        return compile(program, driver, Environment.ofThisProcess());
    }

    /**
     * As {@link #compile(CheckedProgram, Path)}, for the command, which is run in an environment
     * it was given: the driver is started as that environment says a process a run starts is, in
     * its directory, with its variables. What this class offers anyone else is a caller's own
     * process, and no environment is theirs to hand over.
     */
    static byte[] compile(CheckedProgram program, Path driver, Environment environment)
            throws IOException, InterruptedException {
        return run(ProgramWriter.written(program), List.of(), driver, environment);
    }

    /**
     * What a build for a host writes: the object; a header a C or C++ compiler includes; the
     * declarations it includes, which are C and nothing a preprocessor has to run over, for an FFI
     * that reads C declarations; a manifest describing the same functions in the model's terms;
     * and a shared library of the object and the runtime exporting those functions and nothing
     * else.
     */
    public record Library(Path object, Path header, Path declarations, Path manifest,
                          Path library) implements Surface {}

    /**
     * What a build for a host writes for it to read: the object, the header, the declarations and
     * the manifest, which a {@link Library} writes as well, and which are all a binding is
     * generated from.
     */
    public interface Surface {
        Path object();

        Path header();

        Path declarations();

        Path manifest();
    }

    /** A build that linked nothing. */
    private record Unlinked(Path object, Path header, Path declarations, Path manifest)
            implements Surface {}

    /**
     * What {@link #library(CheckedProgram, Path)} writes but the library, into {@code into}:
     * nothing is linked, and every file written is the one a build of the library writes.
     */
    public static Surface surface(CheckedProgram program, Path into)
            throws IOException, InterruptedException {
        return surface(ProgramWriter.written(program), into);
    }

    /** As {@link #surface(CheckedProgram, Path)}, handed to {@code driver}. */
    public static Surface surface(CheckedProgram program, Path into, Path driver)
            throws IOException, InterruptedException {
        return surface(ProgramWriter.written(program), into, driver, Environment.ofThisProcess());
    }

    private static Surface surface(String document, Path into, Path driver,
                                   Environment environment)
            throws IOException, InterruptedException {
        List<Path> written = written(document, List.of(), into, driver, environment, false);
        return new Unlinked(written.get(0), written.get(1), written.get(2), written.get(3));
    }

    /** The program built for a host, into {@code into}, reaching no other build's object. */
    public static Library library(CheckedProgram program, Path into)
            throws IOException, InterruptedException {
        return library(program, List.of(), into);
    }

    /**
     * The program built for a host, into {@code into}.
     *
     * <p>{@code alongside} is every object another build wrote that the program reaches: the same
     * objects an executable of it would be linked with. Each carries what it offers a host, and
     * what the library offers is what all of them carry beside this program's object. A behavior
     * with no body is one of them too: the object of the build that declares it makes the
     * capability a host's implementation of it is handed over as, so nothing is left to link in
     * besides.
     *
     * <p>All of it is written by the driver, from what the objects' emission decided. Nothing here
     * reads the program to say what a host can call: that would be a second answer to a question
     * the driver already answered while writing each object.
     */
    public static Library library(CheckedProgram program, List<byte[]> alongside, Path into)
            throws IOException, InterruptedException {
        return library(ProgramWriter.written(program), alongside, into);
    }

    /**
     * As {@link #library(CheckedProgram, List, Path)}, handed to {@code driver} and not to the one
     * {@link #DRIVER_PROPERTY} names: for a caller that chose its driver itself, as the testkit does.
     */
    public static Library library(CheckedProgram program, List<byte[]> alongside, Path into,
                                  Path driver) throws IOException, InterruptedException {
        return library(program, alongside, into, driver, Environment.ofThisProcess());
    }

    /**
     * As {@link #library(CheckedProgram, List, Path, Path)}, for the command, as
     * {@link #compile(CheckedProgram, Path, Environment)} is: the driver is started in that
     * environment's directory, with its variables.
     */
    static Library library(CheckedProgram program, List<byte[]> alongside, Path into,
                                  Path driver, Environment environment)
            throws IOException, InterruptedException {
        return library(ProgramWriter.written(program), alongside, into, driver, environment);
    }

    /**
     * The driver of release {@code release} for this platform: fetched and kept where it is not, held
     * to the checksum that release carries, and unpacked for the caller from the bytes that were
     * hashed. The caller owns it, and {@link ReleasedDriver#close} deletes it. Refused where this
     * compiler is not that release, or where what came with it is of another release: a driver and a
     * checksum are one release's, and a caller asking for one release's driver from another's
     * compiler would get the wrong one.
     */
    public static ReleasedDriver releasedDriver(String release) throws IOException {
        Fetching fetching = Fetching.of(Environment.ofThisProcess());
        if (!release.equals(fetching.version())) {
            throw new NotFetched("the driver of " + release + " is asked of souther-native-compiler "
                    + fetching.version() + ": the testkit, the compiler and the API are to be of one"
                    + " release");
        }
        Holding held = new Holding();
        try (Holding building = new Holding()) {
            building.hold(held, held::close);
            Path driver = NativeBundle.unpacked(held, fetching);
            building.handOver();
            return new ReleasedDriver(driver, held);
        }
    }

    /** A driver unpacked for whoever asked for it, deleted when they close it. */
    public static final class ReleasedDriver implements AutoCloseable {

        private final Path path;
        private final Holding held;

        private ReleasedDriver(Path path, Holding held) {
            this.path = path;
            this.held = held;
        }

        /** Where the driver is. */
        public Path path() {
            return path;
        }

        @Override
        public void close() throws IOException {
            held.close();
        }
    }

    /**
     * The library a transport document is built into, reaching no other build's object.
     * Package-visible for a test that asks what a binding makes of a document no checked program of
     * today's language writes, as {@link #driven} is for an object.
     */
    static Library library(String document, Path into) throws IOException, InterruptedException {
        return library(document, List.of(), into);
    }

    /** What {@link #library(String, Path)} writes but the library. */
    static Surface surface(String document, Path into) throws IOException, InterruptedException {
        Environment process = Environment.ofThisProcess();
        return surface(document, into, namedDriver(process), process);
    }

    private static Library library(String document, List<byte[]> alongside, Path into)
            throws IOException, InterruptedException {
        Environment process = Environment.ofThisProcess();
        return library(document, alongside, into, namedDriver(process), process);
    }

    private static Library library(String document, List<byte[]> alongside, Path into,
                                   Path driver, Environment environment)
            throws IOException, InterruptedException {
        List<Path> written = written(document, alongside, into, driver, environment, true);
        return new Library(written.get(0), written.get(1), written.get(2), written.get(3),
                written.get(4));
    }

    /**
     * Where the driver wrote each file of a build into {@code into}, in the order it writes them:
     * with the shared library last where {@code linked}, and without it where not.
     */
    private static List<Path> written(String document, List<byte[]> alongside, Path into,
                                      Path driver, Environment environment, boolean linked)
            throws IOException, InterruptedException {
        // What the objects are handed over in is this call's own and nothing of what it answers:
        // a directory that would not delete is said, and the library the driver wrote stands.
        try (Holding held = Holding.saying(environment.err())) {
            Path handed = Files.createTempDirectory(temporary(environment),
                    "souther-native-alongside");
            held.hold(handed, () -> NativeBundle.delete(handed));
            // The place the path reaches, so the driver is handed a name in a directory with no
            // link or `..` in it to be read otherwise.
            List<String> arguments = new ArrayList<>(
                    List.of(linked ? "--library" : "--surface",
                            Place.fileReachedBy(into).toString()));
            for (int at = 0; at < alongside.size(); at++) {
                Path object = handed.resolve(at + ".o");
                Files.write(object, alongside.get(at));
                arguments.add("--with");
                arguments.add(object.toString());
            }
            byte[] said = run(document, arguments, driver, environment);
            // Where the driver wrote each, one to a line, which is how what a shared library is
            // called on this host is said by the side that named it.
            List<Path> written =
                    new String(said, StandardCharsets.UTF_8).lines().map(Path::of).toList();
            if (written.size() != (linked ? 5 : 4)) {
                throw new IOException("the driver said it wrote " + written);
            }
            return written;
        }
    }

    /**
     * The object a transport document is compiled to. Package-visible for a test that asks what the
     * driver does with a document no checked program of today's language writes.
     */
    static byte[] driven(String document) throws IOException, InterruptedException {
        Environment process = Environment.ofThisProcess();
        return run(document, List.of(), namedDriver(process), process);
    }

    /**
     * The temporary directory {@code environment} names, where what a run makes for itself and
     * deletes is made: the run's, as everything else it reads of a process is, and not the JVM's,
     * which a run that was given another directory would otherwise be writing in.
     */
    static Path temporary(Environment environment) throws IOException {
        String named = environment.property("java.io.tmpdir");
        if (named == null) {
            throw new IOException("no temporary directory is named: java.io.tmpdir is not among"
                    + " the properties this is run with");
        }
        return environment.path(named);
    }

    /**
     * What the driver writes on stdout when handed the document with these arguments. It is a
     * process the run starts, so it is started where {@code environment} says the run is, with the
     * variables the run was given and no others: what it starts in turn, a linker among it, finds
     * what the run would.
     */
    private static byte[] run(String document, List<String> arguments, Path driver,
                              Environment environment) throws IOException, InterruptedException {
        if (!Files.isExecutable(driver)) {
            throw new IOException("no driver at " + driver.toAbsolutePath()
                    + ", which `cargo build` in native/ writes");
        }
        List<String> command = new ArrayList<>();
        command.add(driver.toAbsolutePath().toString());
        command.addAll(arguments);

        // What the driver says goes to a file rather than to a pipe this side reads second: two
        // pipes read one after the other deadlock where the one not being read fills up first.
        // The file is this call's own: one that would not delete is said, and changes neither the
        // object the driver wrote nor the reason it wrote none.
        try (Holding held = Holding.saying(environment.err())) {
            Path said = Files.createTempFile(temporary(environment), "souther-native-",
                    ".problems");
            held.hold(said, () -> Files.deleteIfExists(said));
            ProcessBuilder builder = new ProcessBuilder(command)
                    .directory(environment.workingDirectory().toAbsolutePath().toFile())
                    .redirectError(said.toFile());
            builder.environment().clear();
            builder.environment().putAll(environment.variables());
            Process process = builder.start();

            byte[] object;
            int ended;
            try {
                try (OutputStream to = process.getOutputStream()) {
                    to.write(document.getBytes(StandardCharsets.UTF_8));
                }
                try (InputStream from = process.getInputStream()) {
                    object = from.readAllBytes();
                }
                ended = process.waitFor();
            } finally {
                // A driver still running here is one this gave up on, a pipe to it failing or the
                // wait for it interrupted. The JVM it was started from goes on past this call, so
                // nothing else would end it, or the linker it started. Asked to end and not
                // waited for: whether they have ended is not something this call's answer turns on.
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
            // How the driver ended is its exit status, and what it said is beside that whichever
            // way it ended: read after the status has decided the answer, and never deciding it.
            String remarked = saidIn(said);
            if (ended == NOT_LOWERED) {
                throw new NotLowered(remarked);
            }
            if (ended != 0) {
                throw new IOException("the driver could not do it: " + remarked);
            }
            // A driver that did what it was asked may still have something to say: what its
            // linker remarked, or something of its own it could not remove. It is said to
            // whoever the run answers, as what the driver says when it fails is.
            if (!remarked.isEmpty()) {
                environment.err().println(remarked);
            }
            return object;
        }
    }

    /**
     * What the driver said, read from the file its stderr went to. A file that cannot be read,
     * gone or holding bytes that are no text, is said as that in the place of what it held: the
     * driver ended as its status says, a program not lowered stays one, and an object it wrote
     * stays written.
     */
    private static String saidIn(Path said) {
        try {
            return Files.readString(said, StandardCharsets.UTF_8).strip();
        } catch (IOException unread) {
            return "(what the driver said could not be read: " + Why.of(unread) + ")";
        }
    }

    /**
     * The driver {@link #DRIVER_PROPERTY} names among {@code environment}'s properties, which a
     * build that is not a release runs: the one its clone built. A release reads no such property,
     * and runs the driver of its own release.
     */
    static Path namedDriver(Environment environment) throws IOException {
        String named = environment.property(DRIVER_PROPERTY);
        if (named == null) {
            throw new IOException("no driver is named: " + DRIVER_PROPERTY + " is the one place a"
                    + " build that is not a release looks for one (scripts/souther-native names a"
                    + " clone's, and a release runs its own)");
        }
        return environment.path(named);
    }
}
