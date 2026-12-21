package souther.nativecode;

import souther.bindings.BindingGenerator;
import souther.bindings.BindingInput;
import souther.bindings.NotBindable;
import souther.compiler.CompilationSources;
import souther.compiler.CompilationSources.SourceFile;
import souther.compiler.CompileTerms;
import souther.compiler.command.Environment;
import souther.compiler.command.TargetCommand;
import souther.compiler.command.Why;
import souther.compiler.diag.CompileException;
import souther.compiler.io.Place;
import souther.compiler.io.WholeFile;
import souther.compiler.meta.ModulePath;
import souther.compiler.program.CheckedProgram;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Compiles the sources named on the command line into one object file, or builds them into a
 * library for a host and, if asked, the bindings of it.
 *
 * <p>The command {@code souther compile --target native} runs: the souther command line loads this
 * backend's jar beside its own compiler and calls {@link #run} in its own JVM, with what follows
 * the target and the environment its own run was given. So nothing here reads the process: a path,
 * a variable, a property and a stream are each the environment's.
 *
 * <p>Nothing here decides what a library or a binding is. The program is checked once, the driver
 * writes the library from it ({@link NativeCompiler#library}), and each binding is generated from
 * the manifest the driver wrote ({@link BindingGenerator#generate}), never from the program a
 * second time. A binding is written by a generator's jar, which {@code --binding} names: by an id
 * of the catalog ({@link KnownBindings}), or by its coordinate and digest or its path. Both come to
 * one {@link GeneratorSpec}, and are run the one way {@link Bindings} runs a jar.
 *
 * <p>Each directory is replaced whole by what writes it, and each is a directory of its own. Every
 * one of them is written beside where it goes before any is put in place, the library among them,
 * so a binding refused or failed leaves every directory as it was. They are then put in place one
 * after another, the library first; a move that fails there leaves those before it replaced, as a
 * set of renames cannot be one step. What a binding would be refused for whatever the manifest
 * says, a name its language will not take or a directory holding what no generation wrote, is
 * refused before the library is built.
 *
 * <p>Where each goes is the place its path reaches on the file system ({@link Place}), links and
 * {@code ..} taken as the system takes them, and not the path's text with {@code ..} dropped.
 */
public final class Main implements TargetCommand {

    private static final int WROTE_IT = 0;
    private static final int REFUSED = 1;
    private static final int WRONG_COMMAND = 2;

    private static final String USAGE = usage();

    private static String usage() {
        StringBuilder catalog = new StringBuilder();
        for (KnownBindings.Kind kind : KnownBindings.all()) {
            StringBuilder options = new StringBuilder();
            for (String option : kind.options()) {
                options.append(options.isEmpty() ? "" : ", ").append(option).append("=<value>");
            }
            catalog.append("    %-17s %s binding; options: %s\n"
                    .formatted(kind.id(), kind.display(), options));
        }
        return "usage: souther compile --target native [--offline] [-cp <path>] -o <object> <source>...\n"
                + "       souther compile --target native [--offline] [-cp <path>] --library <dir>\n"
                + "           [--with <object>]...\n"
                + "           [--binding <generator> <dir> [--binding-option <key>=<value>]...]...\n"
                + "           <source>...\n"
                + "       souther compile --target native --fetch\n"
                + "       souther compile --target native --help\n"
                + "\n"
                + "  --offline           fetch nothing: use only the driver and the generators already kept\n"
                + "  --fetch             fetch the driver and every generator this does not have, and end\n"
                + "  --help, -h          write this, and end\n"
                + "  -cp <path>          the class path of other builds the program imports, as the souther\n"
                + "                      command takes it (also --class-path)\n"
                + "  -o <object>         where to write the object file\n"
                + "  --library <dir>     where to write the library: object, headers, manifest, shared library\n"
                + "  --with <object>     the object another build the program reaches was compiled to\n"
                + "  --binding <generator> <dir>\n"
                + "                      where to write the binding the generator writes; the generator is\n"
                + "                      one of this compiler's, by its id, or one of someone else's, as\n"
                + "                      groupId:artifactId:version@sha256:<hex> or a path to a jar\n"
                + "  --binding-option <key>=<value>\n"
                + "                      an option of the --binding before it, split at the first =\n"
                + "  <source>            a .sou file, or a directory holding some\n"
                + "\n"
                + "  built-in generators, with the options each takes; which it needs, and what a\n"
                + "  value may be, is the generator's to say:\n"
                + catalog;
    }

    /** What a command asks to be written, each of which is a whole command. */
    sealed interface Output {

        /** What is built from the sources: the only outputs that read them, or a driver. */
        sealed interface Build extends Output {
        }

        /** One object file. */
        record ObjectFile(Destination into) implements Build {
        }

        /** What this needs and does not have, fetched: a command of its own, and writes no build. */
        record Fetch() implements Output {
        }

        /**
         * The usage, asked for with {@code --help} or {@code -h}: written and nothing else, since a
         * command line that asks how it is written is one that did what it asked.
         */
        record Usage() implements Output {
        }

        /** A library, reaching {@code alongside}, and each binding of it asked for. */
        record Library(Destination into, List<Path> alongside, List<HostBinding> bindings)
                implements Build {

            public Library {
                alongside = List.copyOf(alongside);
                bindings = List.copyOf(bindings);
            }
        }
    }

    /**
     * A path the command writes to: as it was named, which is how a line says what was written, and
     * the place it reaches on the file system ({@link Place}), which is where it is written. The
     * place is the one the command was checked against ({@link #placed}), and each thing that writes
     * is handed it rather than asking for it again.
     */
    record Destination(Path named, Path place) {
    }

    /**
     * The generator a binding was asked for with: an id of the catalog, or a jar. What the command
     * reads and nothing more; which jar that is, is {@link GeneratorSpec#of}.
     */
    sealed interface Asked {

        /** A binding of the catalog, by its id. */
        record Standard(KnownBindings.Kind kind) implements Asked {
        }

        /** A generator of someone else's, by its coordinate and digest or its path. */
        record External(GeneratorRef ref) implements Asked {
        }

        /**
         * What {@code --binding} names: an id of the catalog, or else what {@link GeneratorRef#parse}
         * reads. An id holds neither a {@code :} nor ends in {@code .jar}, so none is taken for a
         * jar's coordinate or path.
         */
        static Asked of(String generator, Environment environment) {
            Optional<KnownBindings.Kind> kind = KnownBindings.named(generator);
            if (kind.isPresent()) {
                return new Standard(kind.get());
            }
            return new External(GeneratorRef.parse(generator, environment));
        }
    }

    /**
     * A binding of the library for one host's language, where it is written, and the options it was
     * asked with, each keyed by name. What they mean is its generator's.
     */
    record HostBinding(Asked asked, Destination into, Map<String, String> options) {

        HostBinding {
            options = Map.copyOf(options);
        }

        /** The option that asks for a binding with {@code asked}, as a refusal names it. */
        static String option(Asked asked) {
            return "--binding " + switch (asked) {
                case Asked.Standard standard -> standard.kind().id();
                case Asked.External external -> external.ref().toString();
            };
        }
    }

    /**
     * A command as read: what it writes, from which sources, reading the other builds they import
     * from {@code classPath}, and whether it may fetch what it needs and does not have.
     */
    record Command(Output output, List<Path> sources, List<Path> classPath, boolean offline) {

        /** The program {@code read} is, checked on {@code terms}: the day and the policy of the run
         *  asking for it, and not of the JVM running it. */
        CheckedProgram checked(CompilationSources read, CompileTerms terms) {
            return CheckedProgram.of(read, classPath.isEmpty() ? ModulePath.EMPTY
                    : ModulePath.ofClassPath(classPath), terms);
        }
    }

    /** A command line that is not a command, and why. */
    static final class NotACommand extends Exception {
        NotACommand(String why) {
            super(Objects.requireNonNull(why, "a command refused says why"));
        }
    }

    /** Made by the {@code ServiceLoader} of the command line that loaded this backend's jar. */
    public Main() {
    }

    @Override
    public int run(List<String> arguments, Environment environment) {
        return run(arguments, environment, () -> Fetching.of(environment));
    }

    static int run(List<String> arguments, Environment environment, Fetching allowed) {
        return run(arguments, environment, () -> allowed);
    }

    /**
     * Puts {@code written} at the place {@code into} reaches, whole or not at all ({@link WholeFile}):
     * written beside where it goes and moved there in one step, as a library's directory and a
     * binding's are. Written straight onto the path, a write that failed part of the way would leave
     * the start of an object where the last build's whole one was.
     */
    private static void put(Destination into, byte[] written) throws IOException {
        Files.createDirectories(into.place().getParent());
        WholeFile.replace(into.place(), written);
    }

    /** Where what a command may fetch is read from, asked only once there is a command to run. */
    private interface Allowed {
        Fetching fetching() throws NotFetched;
    }

    private static int run(List<String> arguments, Environment environment, Allowed allowed) {
        PrintStream out = environment.out();
        PrintStream problems = environment.err();
        Command command;
        try {
            command = read(arguments.toArray(String[]::new), environment);
        } catch (NotACommand | InvalidPathException e) {
            // A path no file system reads is the command written wrong, as an option that is
            // none is: said, and not left to end the run as a failure of this code's own.
            problems.println(Why.of(e));
            problems.print(USAGE);
            return WRONG_COMMAND;
        }
        try {
            return switch (command.output()) {
                // Before anything is read of where this fetches from: how the command is written is
                // the same whatever is installed beside it.
                case Output.Usage usage -> {
                    out.print(USAGE);
                    yield WROTE_IT;
                }
                case Output.Fetch fetch -> fetched(environment,
                        fetching(allowed, command, problems));
                case Output.Build build -> built(command, build,
                        fetching(allowed, command, problems), environment);
            };
        } catch (NotFetched e) {
            problems.println(Why.of(e));
            return WRONG_COMMAND;
        }
    }

    private static Fetching fetching(Allowed allowed, Command command, PrintStream problems)
            throws NotFetched {
        return allowed.fetching().withOffline(command.offline()).saying(problems);
    }

    /** What {@code build} asks for, built from the sources the command named. */
    private static int built(Command command, Output.Build build, Fetching fetching,
                             Environment environment) {
        PrintStream out = environment.out();
        PrintStream problems = environment.err();
        CompilationSources read;
        try {
            read = readSources(command.sources());
        } catch (IOException e) {
            problems.println(Why.of(e));
            return WRONG_COMMAND;
        }
        if (read.texts().isEmpty()) {
            problems.println("nothing to compile: no .sou file among what was named");
            return WRONG_COMMAND;
        }

        try {
            // Checked once, on the run's terms, whatever is written of it: a program is the same
            // program for an object file and for a library, and one refused is refused before any
            // driver or generator is started for it.
            CheckedProgram program = command.checked(read, environment.compileTerms());
            switch (build) {
                case Output.ObjectFile object -> {
                    byte[] written;
                    try (Holding held = Holding.saying(problems)) {
                        written = NativeCompiler.compile(program,
                                driver(held, fetching, environment), environment);
                    }
                    put(object.into(), written);
                    out.println("wrote " + object.into().named() + " from " + sources(read));
                }
                case Output.Library library -> {
                    return written(library, read, program, fetching, environment);
                }
            }
        } catch (GeneratorFailed e) {
            problems.println(Why.of(e));
            return REFUSED;
        } catch (CompileException e) {
            Refusal.lines(e, read).forEach(problems::println);
            return REFUSED;
        } catch (NotLowered e) {
            // What this backend has not got round to, which is a different thing from a program
            // the language refuses — so it says which it was rather than one word for both.
            problems.println("this backend does not write that yet: " + Why.of(e));
            return REFUSED;
        } catch (IOException e) {
            problems.println(Why.of(e));
            return WRONG_COMMAND;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            problems.println("interrupted while the driver was running");
            return WRONG_COMMAND;
        }
        return WROTE_IT;
    }

    /**
     * The library and each binding of it asked for. Every generator is loaded and asked its
     * {@code preflight}, and every directory checked, before the library is built; the library and
     * every binding are written before any is put in place, so that one refused or failed leaves
     * every directory as it was. What it holds on the way, each generator loaded and each directory being written, is let
     * go of on every way out, whatever was thrown: a generator closed, and a directory not put in
     * place dropped.
     */
    private static int written(Output.Library library, CompilationSources read,
                               CheckedProgram program, Fetching fetching, Environment environment)
            throws IOException, GeneratorFailed, InterruptedException {
        PrintStream out = environment.out();
        PrintStream problems = environment.err();
        try (Holding held = Holding.saying(problems)) {
            List<Bindings.Generator> generators = new ArrayList<>();
            for (HostBinding binding : library.bindings()) {
                // A generator refuses from wherever its code first runs, its constructor among
                // it, and is answered the same from each.
                try {
                    Bindings.Generator generator = Bindings.load(fetching,
                            GeneratorSpec.of(binding.asked(), fetching, environment),
                            NativeCompiler.temporary(environment));
                    held.hold(generator, () -> closed(generator, problems));
                    generators.add(generator);
                    generator.preflight(binding.options());
                    BindingDirectory.replaceable(binding.into().place(), generator.id());
                } catch (NotBindable e) {
                    problems.println(Why.of(e));
                    return WRONG_COMMAND;
                }
            }
            Path driver = driver(held, fetching, environment);
            List<byte[]> alongside = new ArrayList<>(library.alongside().size());
            for (Path object : library.alongside()) {
                alongside.add(Files.readAllBytes(object));
            }
            // The driver writes the library into a directory of this command's, beside where it
            // goes, and the library is put in place with the bindings and not before them.
            StagedDirectory libraryStaged = StagedDirectory.beside(library.into().place());
            held.hold(libraryStaged, libraryStaged::abandon);
            NativeCompiler.Library built = NativeCompiler.library(
                    program, alongside, libraryStaged.staging(), driver, environment);
            replaceableBy(libraryStaged.target(), built);
            BindingInput input = ManifestReader.input(built.manifest(), built.declarations());
            List<BindingDirectory> staged = new ArrayList<>();
            for (int at = 0; at < generators.size(); at++) {
                HostBinding binding = library.bindings().get(at);
                Bindings.Generator generator = generators.get(at);
                BindingDirectory directory = BindingDirectory.staging(binding.into().place(),
                        new BindingDirectory.Mark(generator.id(), generator.artifact()));
                held.hold(directory, directory::abandon);
                staged.add(directory);
                try {
                    generator.generate(input, directory.staging(), binding.options());
                } catch (NotBindable e) {
                    problems.println("the binding " + binding.into().named() + " is not written: "
                            + Why.of(e));
                    return REFUSED;
                }
                directory.mark();
            }
            // Everything is written by now, marks among it, and what is left is moves.
            libraryStaged.commit(held);
            out.println("wrote the library " + library.into().named() + " from " + sources(read));
            for (int at = 0; at < staged.size(); at++) {
                staged.get(at).commit(held);
                out.println("wrote the binding " + library.bindings().get(at).into().named()
                        + " with " + generators.get(at).named());
            }
            return WROTE_IT;
        }
    }

    /**
     * Refuses {@code target} where it holds anything but what {@code built} is, the files the driver
     * said it wrote: a library replaces the directory it is written to whole, and a directory
     * holding anything else is refused rather than deleted, as the driver refuses one.
     */
    private static void replaceableBy(Path target, NativeCompiler.Library built)
            throws IOException {
        if (!Files.exists(target)) {
            return;
        }
        Set<String> owned = new HashSet<>();
        for (Path file : List.of(built.object(), built.header(), built.declarations(),
                built.manifest(), built.library())) {
            owned.add(file.getFileName().toString());
        }
        try (Stream<Path> held = Files.list(target)) {
            for (Path entry : held.toList()) {
                String name = entry.getFileName().toString();
                if (!owned.contains(name)) {
                    throw new IOException(target + " holds " + name + ", which no build writes,"
                            + " and a build replaces the directory it is written to whole");
                }
            }
        }
    }

    /**
     * Lets go of {@code generator}. A copy of its jar that could not be deleted is said, and left to
     * the system's temporary directory: nothing the command wrote depends on it.
     */
    private static void closed(Bindings.Generator generator, PrintStream problems) {
        try {
            generator.close();
        } catch (IOException e) {
            problems.println("could not delete the copy of " + generator.named() + "'s jar: "
                    + Why.of(e));
        }
    }

    /**
     * The driver a program is handed to. A release runs the bundle of its own release for this
     * platform, verified and unpacked for this command, which {@code held} owns, and reads no property
     * naming another: what it runs is what it holds a checksum for, as for its generators. A build that
     * is not a release has no bundle, and runs the driver its clone built, named by
     * {@link NativeCompiler#DRIVER_PROPERTY}, which is not this command's to delete.
     */
    private static Path driver(Holding held, Fetching fetching, Environment environment)
            throws IOException {
        if (fetching.isRelease()) {
            return NativeBundle.unpacked(held, fetching);
        }
        return NativeCompiler.namedDriver(environment);
    }

    /**
     * {@code --fetch}: what a command may need and this does not have, fetched and kept, and nothing
     * built. It prepares the cache and nothing that runs: no copy of a jar and no driver unpacked.
     */
    private static int fetched(Environment environment, Fetching fetching) {
        PrintStream out = environment.out();
        PrintStream problems = environment.err();
        try {
            if (fetching.isRelease()) {
                out.println("the driver " + NativeBundle.kept(fetching));
            } else {
                out.println("the driver is this build's own, "
                        + NativeCompiler.namedDriver(environment));
            }
            for (KnownBindings.Kind kind : KnownBindings.all()) {
                GeneratorSpec spec = GeneratorSpec.standard(kind, fetching, environment);
                switch (spec.ref()) {
                    case GeneratorRef.Local local ->
                            out.println(spec.display() + " is this build's own, " + local.path());
                    case GeneratorRef.Maven maven -> out.println(spec.display() + " "
                            + GeneratorArtifacts.kept(fetching, maven));
                }
            }
            return WROTE_IT;
        } catch (IOException e) {
            problems.println(Why.of(e));
            return WRONG_COMMAND;
        }
    }

    /**
     * The command {@code args} say, or why they say none: an option that belongs to one output
     * named with the other, or with what it goes with missing, is refused here rather than read as
     * something the command did not mean. A path among them is read as {@code environment} reads
     * one, from the directory the command is run in.
     */
    static Command read(String[] args, Environment environment) throws NotACommand {
        Path object = null;
        Path library = null;
        List<Path> alongside = new ArrayList<>();
        List<Named> named = new ArrayList<>();
        List<Path> sources = new ArrayList<>();
        List<Path> classPath = new ArrayList<>();
        boolean offline = false;
        boolean fetch = false;
        for (int at = 0; at < args.length; at++) {
            String held = args[at];
            switch (held) {
                case "--offline" -> offline = true;
                case "--fetch" -> fetch = true;
                case "--help", "-h" -> {
                    return new Command(new Output.Usage(), List.of(), List.of(), false);
                }
                case "-o" -> object = once(held, object,
                        environment.path(valueOf(args, ++at, held)));
                case "--library" -> library = once(held, library,
                        environment.path(valueOf(args, ++at, held)));
                case "-cp", "--class-path" -> {
                    for (String entry : valueOf(args, ++at, held).split(File.pathSeparator)) {
                        if (!entry.isBlank()) {
                            classPath.add(environment.path(entry));
                        }
                    }
                }
                case "--with" -> alongside.add(environment.path(valueOf(args, ++at, held)));
                case "--binding" -> {
                    String generator = valueOf(args, ++at, held);
                    Asked asking;
                    try {
                        asking = Asked.of(generator, environment);
                    } catch (IllegalArgumentException e) {
                        throw new NotACommand(held + ": " + Why.of(e));
                    }
                    if (asking instanceof Asked.Standard standard && named.stream()
                            .anyMatch(before -> before.asked().equals(standard))) {
                        throw new NotACommand(held + " " + generator + " is named twice");
                    }
                    named.add(new Named(asking,
                            environment.path(valueOf(args, ++at, held + " " + generator)),
                            new LinkedHashMap<>()));
                }
                case "--binding-option" -> {
                    String option = valueOf(args, ++at, held);
                    if (named.isEmpty()) {
                        throw new NotACommand(held + " qualifies the --binding before it, and"
                                + " there is none");
                    }
                    int equals = option.indexOf('=');
                    if (equals <= 0) {
                        throw new NotACommand(held + " is <key>=<value>, and \"" + option
                                + "\" is not");
                    }
                    String key = option.substring(0, equals);
                    Named binding = named.getLast();
                    if (binding.asked() instanceof Asked.Standard standard
                            && !standard.kind().options().contains(key)) {
                        throw new NotACommand("--binding " + standard.kind().id()
                                + " takes no option \"" + key + "\"; it takes "
                                + String.join(", ", standard.kind().options()));
                    }
                    if (binding.options().put(key, option.substring(equals + 1)) != null) {
                        throw new NotACommand(held + " names " + key + " twice for one binding");
                    }
                }
                default -> {
                    if (held.startsWith("-")) {
                        throw new NotACommand("no such option: " + held);
                    } else {
                        sources.add(environment.path(held));
                    }
                }
            }
        }
        if (fetch) {
            if (offline) {
                throw new NotACommand("--fetch and --offline ask for opposite things");
            }
            if (object != null || library != null || !sources.isEmpty() || !alongside.isEmpty()
                    || !classPath.isEmpty() || !named.isEmpty()) {
                throw new NotACommand("--fetch is a command of its own, and takes nothing else");
            }
            return new Command(new Output.Fetch(), List.of(), List.of(), false);
        }
        if (sources.isEmpty()) {
            throw new NotACommand("name the sources to compile");
        }
        if (object != null && library != null) {
            throw new NotACommand("-o and --library are two commands; name one");
        }
        if (library == null) {
            if (!alongside.isEmpty()) {
                throw new NotACommand("--with goes with --library");
            }
            if (!named.isEmpty()) {
                throw new NotACommand("--binding goes with --library");
            }
            if (object == null) {
                throw new NotACommand("-o <object> or --library <dir> says what to write; name one");
            }
            Destination objectAt = placed(List.of("-o"), List.of(object)).getFirst();
            return new Command(new Output.ObjectFile(objectAt), List.copyOf(sources),
                    List.copyOf(classPath), offline);
        }
        List<String> directories = new ArrayList<>(List.of("--library"));
        List<Path> into = new ArrayList<>(List.of(library));
        for (Named binding : named) {
            directories.add(HostBinding.option(binding.asked()));
            into.add(binding.into());
        }
        List<Destination> places = placed(directories, into);
        List<HostBinding> bindings = new ArrayList<>();
        for (int at = 0; at < named.size(); at++) {
            Named binding = named.get(at);
            bindings.add(new HostBinding(binding.asked(), places.get(at + 1), binding.options()));
        }
        return new Command(new Output.Library(places.getFirst(), alongside, bindings),
                List.copyOf(sources), List.copyOf(classPath), offline);
    }

    /**
     * Where what a command writes goes, each path {@code into} the option of the same index names
     * and the place it reaches on the file system ({@link Place}): each a name in a directory, and
     * none holding another, since each is replaced whole. Asked of the places and not of how the
     * paths are spelled, so a path reached through a link is within the directory the link leads
     * into, and a {@code ..} after a link is where the system takes it. The places checked here are
     * the ones written to.
     *
     * <p>Everything written is written beside where it goes and moved there, so what it is written
     * to has a directory it stands in and a name of its own; the root of a file system has neither,
     * and is a command written wrong, said here, where every path that is written to is read, and
     * not found out by each thing that writes one.
     */
    private static List<Destination> placed(List<String> options, List<Path> into)
            throws NotACommand {
        List<Destination> destinations = new ArrayList<>();
        for (int at = 0; at < into.size(); at++) {
            try {
                destinations.add(new Destination(into.get(at), Place.fileReachedBy(into.get(at))));
            } catch (IOException e) {
                throw new NotACommand(options.get(at) + " names " + into.get(at)
                        + ", which is no place to write to: " + Why.of(e));
            }
        }
        for (int one = 0; one < destinations.size(); one++) {
            for (int other = one + 1; other < destinations.size(); other++) {
                Path first = destinations.get(one).place();
                Path second = destinations.get(other).place();
                if (holds(first, second) || holds(second, first)) {
                    throw new NotACommand(options.get(other) + " and " + options.get(one)
                            + " are each replaced whole, so neither can hold the other");
                }
            }
        }
        return destinations;
    }

    /**
     * Whether {@code outer} is {@code inner} or a directory it is under, on some disk: the names on
     * the way are compared as a binding's names of files are
     * ({@link souther.bindings.Output#folded}), since a part
     * of a place not yet made is kept as it was spelled, and a disk that does not tell case apart
     * would make {@code out/lib} and {@code out/LIB} one.
     */
    private static boolean holds(Path outer, Path inner) {
        if (!Objects.equals(outer.getRoot(), inner.getRoot())
                || outer.getNameCount() > inner.getNameCount()) {
            return false;
        }
        for (int at = 0; at < outer.getNameCount(); at++) {
            if (!souther.bindings.Output.folded(outer.getName(at).toString())
                    .equals(souther.bindings.Output.folded(inner.getName(at).toString()))) {
                return false;
            }
        }
        return true;
    }

    /** A {@code --binding} as read so far: its options are added to as the command line goes on. */
    private record Named(Asked asked, Path into, Map<String, String> options) {
    }

    private static String valueOf(String[] args, int at, String option) throws NotACommand {
        if (at == args.length) {
            throw new NotACommand(option + " wants a value");
        }
        return args[at];
    }

    private static <T> T once(String option, T before, T now) throws NotACommand {
        if (before != null) {
            throw new NotACommand(option + " is named twice");
        }
        return now;
    }

    private static String sources(CompilationSources read) {
        int count = read.texts().size();
        return count + (count == 1 ? " source" : " sources");
    }

    /**
     * The sources a command line named, read: a file as itself, and a directory as every
     * {@code .sou} under it, read the way Souther reads a tree of sources.
     *
     * <p>Held as one value from here on, because what the program is checked from, what a lone file
     * with no header is called, and what a refusal is quoted from are one list of texts in one
     * order, and the compile is the one that says which id each gets.
     */
    private static CompilationSources readSources(List<Path> named) throws IOException {
        List<SourceFile> files = new ArrayList<>();
        for (Path path : named) {
            if (Files.isDirectory(path)) {
                files.addAll(CompilationSources.readTree(path));
            } else {
                files.add(new SourceFile(path.toString(),
                        Files.readString(path, StandardCharsets.UTF_8)));
            }
        }
        return CompilationSources.files(files);
    }
}
