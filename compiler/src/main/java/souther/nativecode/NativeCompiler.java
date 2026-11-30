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

    /**
     * The object holding every behavior the program declares.
     *
     * <p>This and the other public way to an object are the testkit's and tests', not the
     * command's, and each input is compiled once in a process ({@link Shared}).
     */
    public static byte[] compile(CheckedProgram program) throws IOException, InterruptedException {
        return driven(ProgramWriter.written(program));
    }

    /**
     * As {@link #compile(CheckedProgram)}, handed to {@code driver} and not to the one
     * {@link #DRIVER_PROPERTY} names: for a caller that chose its driver itself.
     */
    public static byte[] compile(CheckedProgram program, Path driver)
            throws IOException, InterruptedException {
        String document = ProgramWriter.written(program);
        Environment process = Environment.ofThisProcess();
        return Shared.object(document, driver,
                () -> run(document, List.of(), driver, process));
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
                          Path library) {}

    /**
     * The program built for a host, into {@code into}, reaching no other build's object.
     *
     * <p>This and the other public ways to a library are the testkit's and tests', not the
     * command's, and each input is built once in a process ({@link Shared}).
     */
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
     * What a process built, for each input, held so that the same input asked for again is the same
     * five files copied into the place asked for and not a second build.
     *
     * <p>A build is the driver's answer to a transport document and the objects linked beside it,
     * and nothing else: the files name nothing of where they were written (the driver's tests hold
     * the manifest and declarations to it), so the files of one build copied elsewhere are what a
     * build there writes. A copy is another file, so a library copied twice is two libraries to a
     * loader, as two builds are. Only a place with nothing in it yet is answered so: one holding a
     * build already, or anything else, is the driver's to replace or refuse. An object is the bytes
     * the driver answers, held and handed out as a copy. What the driver refuses is not held, and
     * is refused again. The command never builds through this; tests and the testkit, which build
     * one model in many places, do.
     */
    private static final class Shared {

        private static final java.util.concurrent.ConcurrentHashMap<String, Shared> BUILT =
                new java.util.concurrent.ConcurrentHashMap<>();

        private static Path kept;

        private static final java.util.concurrent.ConcurrentHashMap<String, Shared> COMPILED =
                new java.util.concurrent.ConcurrentHashMap<>();

        private Library built;

        private byte[] object;

        private interface Build {
            Library into(Path into) throws IOException, InterruptedException;
        }

        private interface Compile {
            byte[] object() throws IOException, InterruptedException;
        }

        /** The object the driver compiles {@code document} to, compiled once, a copy each time. */
        static byte[] object(String document, Path driver, Compile compile)
                throws IOException, InterruptedException {
            Shared shared = COMPILED.computeIfAbsent(key(document, List.of(), driver),
                    key -> new Shared());
            synchronized (shared) {
                if (shared.object == null) {
                    shared.object = compile.object();
                }
                return shared.object.clone();
            }
        }

        static Library library(String document, List<byte[]> alongside, Path into, Path driver,
                               Build build) throws IOException, InterruptedException {
            if (Files.exists(into) && !empty(into)) {
                return build.into(into);
            }
            Shared shared = BUILT.computeIfAbsent(key(document, alongside, driver),
                    key -> new Shared());
            synchronized (shared) {
                if (shared.built == null) {
                    Library built = build.into(into);
                    shared.built = copied(built, keptFor(shared));
                    return built;
                }
            }
            return copied(shared.built, into);
        }

        private static boolean empty(Path into) throws IOException {
            if (!Files.isDirectory(into)) {
                return false;
            }
            try (var in = Files.list(into)) {
                return in.findAny().isEmpty();
            }
        }

        /** Where a build's files are kept, apart from every caller's, until the process ends. */
        private static synchronized Path keptFor(Shared shared) throws IOException {
            if (kept == null) {
                kept = Files.createTempDirectory("souther-native-builds");
                Path removed = kept;
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    try {
                        NativeBundle.delete(removed);
                    } catch (IOException ignored) {
                        // A directory under the temporary one, left where it could not be removed.
                    }
                }));
            }
            return Files.createTempDirectory(kept, "build");
        }

        /** The five files of {@code built}, copied into {@code into}, which is made where needed. */
        private static Library copied(Library built, Path into) throws IOException {
            Files.createDirectories(into);
            Path at = Place.fileReachedBy(into);
            List<Path> copies = new ArrayList<>(5);
            for (Path file : List.of(built.object(), built.header(), built.declarations(),
                    built.manifest(), built.library())) {
                Path copy = at.resolve(file.getFileName());
                Files.copy(file, copy, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES);
                copies.add(copy);
            }
            return new Library(copies.get(0), copies.get(1), copies.get(2), copies.get(3),
                    copies.get(4));
        }

        /** The input a build is the driver's answer to: the document, each object, the driver. */
        private static String key(String document, List<byte[]> alongside, Path driver)
                throws IOException {
            java.security.MessageDigest digest;
            try {
                digest = java.security.MessageDigest.getInstance("SHA-256");
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException("every Java platform has SHA-256", e);
            }
            byte[] text = document.getBytes(StandardCharsets.UTF_8);
            digest.update(java.nio.ByteBuffer.allocate(Long.BYTES).putLong(text.length).array());
            digest.update(text);
            for (byte[] object : alongside) {
                digest.update(java.nio.ByteBuffer.allocate(Long.BYTES).putLong(object.length).array());
                digest.update(object);
            }
            Path at = driver.toAbsolutePath();
            digest.update((at + "\0" + Files.size(at) + "\0" + Files.getLastModifiedTime(at))
                    .getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest.digest());
        }
    }

    /**
     * As {@link #library(CheckedProgram, List, Path)}, handed to {@code driver} and not to the one
     * {@link #DRIVER_PROPERTY} names: for a caller that chose its driver itself, as the testkit does.
     */
    public static Library library(CheckedProgram program, List<byte[]> alongside, Path into,
                                  Path driver) throws IOException, InterruptedException {
        String document = ProgramWriter.written(program);
        Environment process = Environment.ofThisProcess();
        return Shared.library(document, alongside, into, driver,
                at -> library(document, alongside, at, driver, process));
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

    private static Library library(String document, List<byte[]> alongside, Path into)
            throws IOException, InterruptedException {
        Environment process = Environment.ofThisProcess();
        Path driver = namedDriver(process);
        return Shared.library(document, alongside, into, driver,
                at -> library(document, alongside, at, driver, process));
    }

    private static Library library(String document, List<byte[]> alongside, Path into,
                                   Path driver, Environment environment)
            throws IOException, InterruptedException {
        // What the objects are handed over in is this call's own and nothing of what it answers:
        // a directory that would not delete is said, and the library the driver wrote stands.
        try (Holding held = Holding.saying(environment.err())) {
            Path handed = Files.createTempDirectory("souther-native-alongside");
            held.hold(handed, () -> NativeBundle.delete(handed));
            // The place the path reaches, so the driver is handed a name in a directory with no
            // link or `..` in it to be read otherwise.
            List<String> arguments = new ArrayList<>(
                    List.of("--library", Place.fileReachedBy(into).toString()));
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
            if (written.size() != 5) {
                throw new IOException("the driver said it wrote " + written);
            }
            return new Library(written.get(0), written.get(1), written.get(2), written.get(3),
                    written.get(4));
        }
    }

    /**
     * The object a transport document is compiled to. Package-visible for a test that asks what the
     * driver does with a document no checked program of today's language writes.
     */
    static byte[] driven(String document) throws IOException, InterruptedException {
        Environment process = Environment.ofThisProcess();
        Path driver = namedDriver(process);
        return Shared.object(document, driver, () -> run(document, List.of(), driver, process));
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
            Path said = Files.createTempFile("souther-native-", ".problems");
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
