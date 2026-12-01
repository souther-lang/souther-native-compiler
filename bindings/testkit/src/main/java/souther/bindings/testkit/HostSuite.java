package souther.bindings.testkit;

import souther.bindings.BindingInput;
import souther.nativecode.ManifestReader;
import souther.nativecode.NativeCompiler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Every host program the tests of one binding run, built as one program before the tests start.
 *
 * <p>A test of a binding is a host: a library built from a model, the binding generated from its
 * manifest, and a program over the binding that prints what the test compares. Built one at a
 * time, each host is a toolchain started, a lint run and a binary linked, and the link is most of
 * it. So a test declares its host as a {@link Scenario} in a static field of its class, and before
 * any test runs, {@link HostsBuilt} builds the hosts of every class about to run: every library and
 * binding at once, then one workspace holding every binding and one program holding every host's
 * main, linted once and linked once. A test then runs its own host, a process of that program told
 * which main to call, and holds what it printed. What a test takes is that run, and what every test
 * shares is built where no test is timed.
 *
 * <p>What is linted is what was before, every binding a test generates, since the workspace holds
 * every one of them. A host's main is the program a test wrote, moved into a package or a module of
 * its own and called by name, and reads its arguments as it did. What a test runs must build: a
 * host that must not is a refusal a test asks of a toolchain on its own.
 *
 * <p>A language says three things ({@link #generate}, {@link #check} and {@link #build}), and
 * nothing else here is said twice.
 */
public abstract class HostSuite {

    /** What the program is told which host's main to call by, beside the arguments a host reads. */
    public static final String SCENARIO = "SOUTHER_SCENARIO";

    /** One host a test runs: the suite it is built in, its main, and what it is built over. */
    public record Scenario(HostSuite suite, String main, Preparation preparation) {
    }

    /** What a host is built over, made in a directory of its own. */
    @FunctionalInterface
    public interface Preparation {
        Prepared in(Path into) throws IOException, InterruptedException;
    }

    /** The bindings a host depends on, and the arguments it is run with. */
    public record Prepared(List<Bound> bindings, List<String> arguments) {

        public Prepared {
            bindings = List.copyOf(bindings);
            arguments = List.copyOf(arguments);
        }
    }

    /** A binding to generate: what it is generated from, and the name a host imports it by. */
    public record Bound(BindingInput input, String name) {
    }

    /** A host as the program holds it: what it is called, its main, and its bindings, written. */
    protected record Host(String name, String main, List<Written> bindings) {
    }

    /** A binding as it was written: the name it is imported by and where it stands. */
    protected record Written(String name, Path root) {
    }

    /** {@code library} bound as {@code binding}, and a host run with its path. */
    public static Prepared bound(TestLibrary library, String binding) {
        return new Prepared(List.of(new Bound(library.bindingInput(), binding)),
                List.of(library.library().toString()));
    }

    /** {@code library}, which a document built, bound as {@code binding}, and run with its path. */
    public static Prepared bound(NativeCompiler.Library library, String binding)
            throws IOException {
        return new Prepared(List.of(new Bound(ManifestReader.input(library.manifest(),
                library.declarations()), binding)), List.of(library.library().toString()));
    }

    /**
     * What each plan running built, the plan started last on top, one that declares no host among
     * them: each scenario it declares and the program it was built into, or what kept that from
     * building. A test asks the one on top, as a fixture's test asks the plan started last. A
     * suite builds into one directory, so a plan started while another runs builds nothing, and
     * each scenario it declares is refused; what the plan it was started in built is not touched.
     */
    private static final java.util.Deque<Map<Scenario, Ready>> PLANS =
            new java.util.ArrayDeque<>();

    /** A host of this suite over {@code preparation}, whose main is {@code main}. */
    public final Scenario scenario(String main, Preparation preparation) {
        return new Scenario(this, main, preparation);
    }

    /**
     * The common host of this suite: one library built from {@code modules}, bound as
     * {@code binding}, and run with the library's path.
     */
    public final Scenario scenario(String main, String binding, String... modules) {
        return scenario(main, into ->
                bound(SoutherBindingTest.compile(into.resolve("library"), modules), binding));
    }

    /** Writes the binding of {@code input} into {@code into}, imported as {@code name}. */
    protected abstract void generate(BindingInput input, Path into, String name)
            throws IOException;

    /** Refuses what the binding generated in {@code root} holds that the language's tests refuse. */
    protected abstract void check(Path root) throws IOException, InterruptedException;

    /**
     * Writes one workspace of every host in {@code into}, lints every binding, and builds the
     * program, which calls a host's main where {@link #SCENARIO} names it.
     *
     * @return the program
     */
    protected abstract Path build(Path into, List<Host> hosts)
            throws IOException, InterruptedException;

    /** What {@code scenario}'s host printed, where it ended well and said nothing else. */
    public static String ran(Scenario scenario) throws IOException, InterruptedException {
        Ready host;
        synchronized (HostSuite.class) {
            Map<Scenario, Ready> running = PLANS.peek();
            host = running == null ? null : running.get(scenario);
        }
        if (host == null) {
            throw new AssertionError("a scenario no static field of a class about to run declares");
        }
        Path program = host.program().get();
        List<String> command = new ArrayList<>();
        command.add(program.toString());
        command.addAll(host.arguments());
        Path said = Files.createTempFile("host-", ".said");
        try {
            ProcessBuilder builder = new ProcessBuilder(command).redirectError(said.toFile());
            builder.environment().put(SCENARIO, host.name());
            Process process = builder.start();
            String printed =
                    new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int status = process.waitFor();
            String saidThere = Files.readString(said, StandardCharsets.UTF_8);
            if (status != 0 || !saidThere.isEmpty()) {
                throw new AssertionError("host " + host.name() + " ended with " + status
                        + "\nprinted:\n" + printed + "\nsaid:\n" + saidThere);
            }
            return printed;
        } finally {
            Files.deleteIfExists(said);
        }
    }

    /** A host built: its name in the program, the arguments it is run with, and the program. */
    private record Ready(String name, List<String> arguments, Program program) {
    }

    /** A program, or what kept it from building, which every host in it is told. */
    private record Program(Path built, Throwable failed) {

        Path get() throws IOException, InterruptedException {
            switch (failed) {
                case null -> {
                    return built;
                }
                case IOException it -> throw it;
                case InterruptedException it -> throw it;
                case RuntimeException it -> throw it;
                case Error it -> throw it;
                default -> throw new IOException(failed);
            }
        }
    }

    /**
     * Builds {@code scenarios}, each named as the map says, as one program. What kept it from
     * building is kept and thrown to each test that runs one of them, rather than here, where no
     * test would be told.
     */
    private Map<Scenario, Ready> build(Map<Scenario, String> scenarios) {
        Map<Scenario, Prepared> prepared = new LinkedHashMap<>();
        Program program;
        try {
            Path into = emptied(target().resolve("hosts"));
            prepared = prepared(scenarios, into);
            List<Host> hosts = new ArrayList<>();
            Map<String, String> imported = new LinkedHashMap<>();
            for (Map.Entry<Scenario, Prepared> each : prepared.entrySet()) {
                String name = scenarios.get(each.getKey());
                List<Written> bindings = new ArrayList<>();
                for (int at = 0; at < each.getValue().bindings().size(); at++) {
                    String binding = each.getValue().bindings().get(at).name();
                    String earlier = imported.putIfAbsent(binding, name);
                    if (earlier != null) {
                        throw new AssertionError("hosts " + earlier + " and " + name
                                + " both import a binding as " + binding
                                + ", and one program holds them both");
                    }
                    bindings.add(new Written(binding, into.resolve(name).resolve("binding" + at)));
                }
                hosts.add(new Host(name, each.getKey().main(), bindings));
            }
            program = new Program(build(into, hosts), null);
        } catch (Throwable failed) {
            program = new Program(null, failed);
        }
        Map<Scenario, Ready> built = new LinkedHashMap<>();
        for (Map.Entry<Scenario, String> each : scenarios.entrySet()) {
            Prepared made = prepared.get(each.getKey());
            built.put(each.getKey(), new Ready(each.getValue(),
                    made == null ? List.of() : made.arguments(), program));
        }
        return built;
    }

    /**
     * A plan starting, which declares {@code suites}' scenarios, each by its name: built where no
     * other plan runs, and every one refused where one does.
     */
    static synchronized void started(Map<HostSuite, Map<Scenario, String>> suites) {
        Map<Scenario, Ready> ready = new LinkedHashMap<>();
        if (PLANS.isEmpty()) {
            suites.forEach((suite, scenarios) -> ready.putAll(suite.build(scenarios)));
        } else {
            Program refused = new Program(null, new AssertionError("a plan started while another"
                    + " runs in this JVM builds no host: each suite builds into one directory"));
            suites.values().forEach(scenarios -> scenarios.forEach((scenario, name) ->
                    ready.put(scenario, new Ready(name, List.of(), refused))));
        }
        PLANS.push(ready);
    }

    /** The plan started last ending: what it built, or refused, is let go of. */
    static synchronized void ended() {
        PLANS.pop();
    }

    /**
     * The build directory of the module the suite is a test of: where the workspace stands from one
     * run to the next, at one path, since a toolchain's cache is keyed by the paths it built from,
     * and a workspace written somewhere new each run is built cold each run.
     */
    private Path target() throws IOException {
        try {
            return Path.of(getClass().getProtectionDomain().getCodeSource().getLocation().toURI())
                    .getParent();
        } catch (java.net.URISyntaxException e) {
            throw new IOException(e);
        }
    }

    /** {@code directory}, with nothing in it: what an earlier run wrote there is gone. */
    private static Path emptied(Path directory) throws IOException {
        if (Files.exists(directory)) {
            try (java.util.stream.Stream<Path> walked = Files.walk(directory)) {
                for (Path each : walked.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.delete(each);
                }
            }
        }
        return Files.createDirectories(directory);
    }

    /** What each scenario is built over, its bindings generated and checked, all at once. */
    private Map<Scenario, Prepared> prepared(Map<Scenario, String> scenarios, Path into)
            throws IOException, InterruptedException {
        Map<Scenario, Future<Prepared>> preparing = new LinkedHashMap<>();
        Map<Scenario, Prepared> prepared = new LinkedHashMap<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            scenarios.forEach((scenario, name) -> preparing.put(scenario,
                    pool.submit(() -> prepared(scenario, into.resolve(name)))));
            for (Map.Entry<Scenario, Future<Prepared>> each : preparing.entrySet()) {
                try {
                    prepared.put(each.getKey(), each.getValue().get());
                } catch (ExecutionException e) {
                    new Program(null, e.getCause()).get();
                }
            }
        }
        return prepared;
    }

    private Prepared prepared(Scenario scenario, Path into) throws IOException, InterruptedException {
        Prepared prepared = scenario.preparation().in(into.resolve("libraries"));
        for (int at = 0; at < prepared.bindings().size(); at++) {
            Bound bound = prepared.bindings().get(at);
            Path binding = into.resolve("binding" + at);
            Files.createDirectories(binding);
            generate(bound.input(), binding, bound.name());
            check(binding);
        }
        return prepared;
    }
}
