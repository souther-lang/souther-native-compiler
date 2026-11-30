package souther.nativecode;

import souther.compiler.program.CheckedProgram;
import souther.nativecode.transport.ProgramWriter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What the tests build, built once per what it is built from.
 *
 * <p>Each stage is decided by its own inputs and by nothing after it, under the one toolchain
 * this build made: the driver, the runtime's archive and what it is linked with are read where
 * this build left them, and are not in any key, so they are taken not to change while the JVM
 * runs. Beside that, an object is decided by the transport document; an executable by the object,
 * the objects linked beside it, and the C source of the harness; which entry a run reaches is
 * decided when it runs and is in neither. So the
 * object is kept under the document itself, and the executable under the document, the bytes
 * beside it and the harness source itself. Nothing is reduced to a digest or to a description of
 * what the harness says, because a key that describes has to be told each time the harness learns
 * to say something more, and a key that is the source is not.
 *
 * <p>Held for as long as the JVM runs the tests and removed when it stops, so no test owns
 * anything it was handed. Asking for one that is being built waits for that build instead of
 * starting a second.
 */
final class NativeArtifacts {

    /**
     * Bytes as a value: copied when made and when read out, and equal by what they hold. An array
     * handed across this boundary stays its owner's, so what the cache keys on, what it links and
     * what it hands back are the same bytes and nobody's later write reaches them.
     */
    static final class Bytes {
        private final byte[] held;
        private final int hash;

        Bytes(byte[] given) {
            this.held = given.clone();
            // Worked out once: nothing writes to what is held, and a key hashed again on every
            // lookup costs the lookup as much as the bytes are long.
            this.hash = Arrays.hashCode(held);
        }

        byte[] copy() {
            return held.clone();
        }

        @Override
        public boolean equals(java.lang.Object other) {
            return other instanceof Bytes it && Arrays.equals(held, it.held);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    /** What the linker was handed to make one executable. */
    private record Linked(String document, List<Bytes> alongside, String harness,
                          List<RuntimeStandIn> runtime) {}

    /**
     * A C function standing in for the runtime's function {@code symbol} where the program calls
     * it: {@code parameters} and {@code answers} as C writes them, and {@code definition} its body.
     *
     * <p>Not a second definition of {@code symbol}, which the runtime's archive already has and a
     * linker refuses twice. The program's object names the function it calls by a symbol, so the
     * name is written over in the object with one of the same length, {@link #STANDING_IN} in place
     * of {@code souther_}, and the harness defines that. Nothing the runtime calls of its own is
     * pointed elsewhere.
     */
    record RuntimeStandIn(String symbol, String parameters, String answers, String definition) {

        /** What a stand-in's name begins with in place of {@code souther_}: as long, so that no
         * offset in the object moves. */
        static final String STANDING_IN = "standin_";

        RuntimeStandIn {
            if (!symbol.startsWith("souther_")) {
                throw new IllegalArgumentException(symbol + " is not one of the runtime's");
            }
        }

        String standing() {
            return STANDING_IN + symbol.substring("souther_".length());
        }

        String defined() {
            return answers + " " + standing() + "(" + parameters + ") {\n" + definition + "\n}\n";
        }

        /**
         * {@code object} with the symbol {@link #symbol} named {@link #standing} instead, where its
         * symbol table names it and nowhere else: text the program holds that spells the same
         * name is left as it is.
         */
        byte[] pointedAway(byte[] object) {
            Names names = Names.of(object);
            byte[] name = (names.prefix() + symbol).getBytes(StandardCharsets.US_ASCII);
            byte[] standing = (names.prefix() + standing()).getBytes(StandardCharsets.US_ASCII);
            int written = 0;
            // Each name in the table starts after the nought that ends the one before it, the
            // first after the nought the table starts with.
            for (int at = names.from() + 1; at + name.length < names.to(); at++) {
                if (object[at - 1] == 0 && object[at + name.length] == 0
                        && Arrays.equals(object, at, at + name.length, name, 0, name.length)) {
                    System.arraycopy(standing, 0, object, at, standing.length);
                    written++;
                }
            }
            if (written != 1) {
                throw new AssertionError("the program's symbol table names " + symbol + " "
                        + written + " times, and not once");
            }
            return object;
        }
    }

    /**
     * Where an object's symbol table keeps the names of its symbols, and what a name is written
     * with before it: Mach-O's string table, after `LC_SYMTAB`, each name after an underscore, and
     * ELF's, the section the symbol table's `sh_link` names, each name as it is. These two are the
     * formats the tests link on (`tests/support/mod.rs` refuses any other host), and anything else
     * is refused here.
     */
    private record Names(int from, int to, String prefix) {

        static Names of(byte[] object) {
            java.nio.ByteBuffer read = java.nio.ByteBuffer.wrap(object)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
            if (read.getInt(0) == 0xfeedfacf) {
                int commands = read.getInt(16);
                int at = 32;
                for (int command = 0; command < commands; command++) {
                    if (read.getInt(at) == 0x2) {
                        int from = read.getInt(at + 16);
                        return new Names(from, from + read.getInt(at + 20), "_");
                    }
                    at += read.getInt(at + 4);
                }
                throw new AssertionError("a Mach-O object with no LC_SYMTAB");
            }
            if (read.getInt(0) == 0x464c457f && object[4] == 2 && object[5] == 1) {
                long sections = read.getLong(0x28);
                int size = Short.toUnsignedInt(read.getShort(0x3a));
                int count = Short.toUnsignedInt(read.getShort(0x3c));
                for (int section = 0; section < count; section++) {
                    int header = Math.toIntExact(sections + (long) section * size);
                    if (read.getInt(header + 4) == 2) {
                        int names = Math.toIntExact(
                                sections + (long) read.getInt(header + 0x28) * size);
                        int from = Math.toIntExact(read.getLong(names + 0x18));
                        return new Names(from, from + Math.toIntExact(read.getLong(names + 0x20)),
                                "");
                    }
                }
                throw new AssertionError("an ELF object with no symbol table");
            }
            throw new AssertionError("an object neither 64-bit Mach-O nor 64-bit little-endian ELF");
        }
    }

    /**
     * An object, and the symbols it defines.
     *
     * <p>The symbols are asked of the object the first time they are asked for, and kept. Most
     * objects are never asked: one built to be linked beside another build's is handed over as
     * bytes, and an `nm` run for each of those was a process started for nothing.
     */
    static final class Built {
        private final String document;
        private final Bytes bytes;
        private Set<String> defined;

        private Built(String document, Bytes bytes) {
            this.document = document;
            this.bytes = bytes;
        }

        /** The document the object was compiled from, which is what decides it. */
        String document() {
            return document;
        }

        Bytes bytes() {
            return bytes;
        }

        synchronized Set<String> defined() throws IOException, InterruptedException {
            if (defined == null) {
                defined = Set.copyOf(Measured.stage("symbols", () -> definedIn(bytes.copy())));
            }
            return defined;
        }
    }

    /**
     * Each object, under the document it was compiled from; each executable, under what it was
     * linked of beside the toolchain. Each is kept for as long as the JVM runs and handed to
     * whichever plan asks: it never changes, and nothing a plan starts is kept with it. One being made is made once however many ask
     * ({@link Kept}).
     */
    private static final Kept<String, Built> OBJECTS = Kept.every();
    private static final Kept<Linked, Path> EXECUTABLES = Kept.every();

    private static final AtomicInteger NUMBER = new AtomicInteger();

    /** What every executable is linked against. */
    private static final Path RUNTIME =
            Repository.file("native", "target", "debug", "libsouther_native_runtime.a");

    /**
     * What the archive needs linked after it, which the runtime's build writes beside it, one
     * argument to a line. Not a list of libraries written here: which ones the archive needs is
     * the target's and the toolchain's to say, and linking it without them works where the linker
     * adds them itself and fails on the first Linux that does not.
     */
    private static final Path REQUIREMENTS =
            RUNTIME.resolveSibling("libsouther_native_runtime.link");

    private static final Path ROOT = root();

    private NativeArtifacts() {}

    private static Path root() {
        try {
            Path root = Files.createTempDirectory("souther-native-artifacts");
            Runtime.getRuntime().addShutdownHook(new Thread(() -> remove(root)));
            return root;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The program compiled to an object, for a test that needs one to link and is not asking
     * about the compiler. A test whose question is what compiling does calls
     * {@link NativeCompiler#compile} itself, so that what it observes is not an earlier answer.
     */
    static byte[] object(CheckedProgram program) throws IOException, InterruptedException {
        Fixture.building("an object");
        return built(program).bytes().copy();
    }

    /**
     * The program written out, as the driver is handed it, and the object the driver compiled it
     * to: written each time it is asked for, which a plan counts, and compiled the first time its
     * document is, which a plan counts too.
     */
    static Built built(CheckedProgram program) throws IOException, InterruptedException {
        Fixture.building("an object");
        String document = Measured.quietly("document", () -> ProgramWriter.written(program));
        counted(WRITTEN, document);
        try {
            return OBJECTS.of(document, it -> {
                counted(COMPILED, it);
                return new Built(it, new Bytes(Measured.stage("compile",
                        () -> NativeCompiler.driven(it))));
            });
        } catch (IOException | InterruptedException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    /** The executable the linker makes of these, which is one wherever and however often asked. */
    static Path executable(CheckedProgram program, List<Bytes> alongside, String harness)
            throws IOException, InterruptedException {
        Fixture.building("an executable");
        return executable(built(program), alongside, harness, List.of());
    }

    /**
     * The executable the linker makes of {@code object} and these, with calls of the runtime's
     * functions the program makes answered by stand-ins: linked the first time they are asked
     * for, which a plan counts, and found after.
     */
    static Path executable(Built object, List<Bytes> alongside, String harness,
                           List<RuntimeStandIn> runtime) throws IOException, InterruptedException {
        Fixture.building("an executable");
        counted(ASKED, object.document());
        Linked key = new Linked(object.document(), List.copyOf(alongside), harness,
                List.copyOf(runtime));
        try {
            return EXECUTABLES.of(key, it -> {
                counted(LINKED, it.document());
                return link(object.bytes(), it.alongside(), it.harness(), it.runtime());
            });
        } catch (IOException | InterruptedException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    /**
     * An object no program here was compiled to, linked with a harness and not kept: a test that
     * compiled a document itself is asking about that document, and nothing else will ask again.
     */
    static Path linked(byte[] object, String harness) throws IOException, InterruptedException {
        Fixture.building("an executable");
        return link(new Bytes(object), List.of(), harness, List.of());
    }

    /**
     * How many times each program was written out, compiled and linked in this JVM, by its
     * document: kept as long as what it counts is, since an object compiled for one plan is the
     * object every later plan is handed.
     */
    private static final java.util.concurrent.ConcurrentMap<String, AtomicInteger> COUNTED =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final String WRITTEN = "written ";
    private static final String COMPILED = "compiled ";
    private static final String ASKED = "asked ";
    private static final String LINKED = "linked ";

    private static void counted(String what, String document) {
        COUNTED.computeIfAbsent(what + document, it -> new AtomicInteger()).incrementAndGet();
    }

    /**
     * How many times this program has been written out, compiled, asked for as an executable and
     * linked in this JVM, for a test holding a build to happening once however many ask, and
     * asking a question of it to do none of them: an executable found where it was kept is
     * counted as asked for all the same, so a question that went looking for one is seen to.
     */
    static Builds builds(CheckedProgram program) {
        String document = ProgramWriter.written(program);
        return new Builds(count(WRITTEN + document), count(COMPILED + document),
                count(ASKED + document), count(LINKED + document));
    }

    private static int count(String key) {
        AtomicInteger count = COUNTED.get(key);
        return count == null ? 0 : count.get();
    }

    /** How many times one program was written out, compiled, asked for linked, and linked. */
    record Builds(int writings, int compilations, int executablesAsked, int links) {}


    private static Path link(Bytes object, List<Bytes> alongside, String harness,
                             List<RuntimeStandIn> runtime)
            throws IOException, InterruptedException {
        Path into = Files.createDirectory(ROOT.resolve(Integer.toString(NUMBER.getAndIncrement())));
        Path source = into.resolve("harness.c");
        StringBuilder written = new StringBuilder(harness);
        byte[] bytes = object.copy();
        for (RuntimeStandIn standIn : runtime) {
            written.append(standIn.defined());
            bytes = standIn.pointedAway(bytes);
        }
        Files.writeString(source, written, StandardCharsets.UTF_8);
        Path program = into.resolve("program.o");
        Files.write(program, bytes);
        Path executable = into.resolve("run");

        List<String> command = new ArrayList<>(List.of("cc", "-o", executable.toString(),
                source.toString(), program.toString()));
        for (int at = 0; at < alongside.size(); at++) {
            Path beside = into.resolve("alongside." + at + ".o");
            Files.write(beside, alongside.get(at).copy());
            command.add(beside.toString());
        }
        command.add(RUNTIME.toString());
        command.addAll(requirements());
        Measured.stage("link", () -> said(command));
        return executable;
    }

    /** The arguments the runtime's archive is linked with after it, as its build wrote them. */
    private static List<String> requirements() throws IOException {
        if (!Files.isRegularFile(REQUIREMENTS)) {
            throw new IOException(REQUIREMENTS + " is not there: the runtime's build writes it"
                    + " beside the archive, and an archive without it says nothing of what it needs");
        }
        return Files.readAllLines(REQUIREMENTS, StandardCharsets.UTF_8).stream()
                .map(String::strip).filter(it -> !it.isEmpty()).toList();
    }

    /**
     * Every symbol an object defines, spelt the way the linker on this platform spells it.
     *
     * <p>What the object carries is asked of the object. A test that worked it out from what the
     * compiler is documented to emit would hold its own reading of that against itself.
     */
    private static Set<String> definedIn(byte[] bytes) throws IOException, InterruptedException {
        Path file = Files.createTempFile(ROOT, "symbols", ".o");
        Files.write(file, bytes);
        Set<String> defined = new HashSet<>();
        for (String line : said(List.of("nm", "-g", file.toString())).lines().toList()) {
            String[] fields = line.trim().split("\\s+");
            // `address type name`; an undefined symbol has no address and is not defined here.
            if (fields.length == 3 && !fields[1].equals("U")) {
                defined.add(fields[2]);
            }
        }
        Files.delete(file);
        return defined;
    }

    private static String said(List<String> command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String said = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new AssertionError(command.get(0) + " failed: " + said);
        }
        return said;
    }

    private static void remove(Path root) {
        try (var walked = Files.walk(root)) {
            walked.sorted((a, b) -> b.getNameCount() - a.getNameCount()).forEach(it -> {
                try {
                    Files.deleteIfExists(it);
                } catch (IOException e) {
                    // Left for the operating system's own temporary cleanup.
                }
            });
        } catch (IOException e) {
            // The same.
        }
    }
}
