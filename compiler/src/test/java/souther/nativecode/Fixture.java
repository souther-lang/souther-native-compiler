package souther.nativecode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Something a test class needs built, declared in a static field and built before any test of the
 * plan runs: a program checked, an object compiled, an executable linked.
 *
 * <p>A test should cost what its point needs, and building what it asks of is not that point. Built
 * the first time a test asked for it, a program was paid for by whichever test of its class ran
 * first, which is how nearly every test above a third of a second came to be one (#181). So what a
 * class needs is said where nothing runs, and {@link FixturesBuilt} builds every one of the classes
 * about to run, and everything those are built from, before the first of them starts.
 *
 * <p>What one is built from is said when it is declared and not found out while it builds: {@link
 * #map}, {@link #combine} and {@link #all} make one of others, and what making it is handed is
 * their values. A fixture is never made of one it could only reach by asking for it, so nothing
 * waits on another while it is being built, and none can be built of itself.
 *
 * <p>{@link #get} builds nothing and waits for nothing: it is what the plan running built, or what
 * kept it from being built, thrown to the test asking, or a refusal where the plan running does
 * not declare it. A test whose point is the building does that itself and says so
 * ({@link BuildsInTheTest}): {@link EveryTestBuildsOnlyWhatItAsksOfTest} holds the tests to it as
 * they are written, and {@link #building} the tests' own helpers as they run.
 *
 * <p>Nothing here knows what is built. What a program, an object or a run is, and what each is
 * built of, are said by {@link Checked}, {@link NativeArtifacts} and {@link Running}.
 *
 * @param <T> what is built
 */
public final class Fixture<T> {

    /** How a fixture with nothing before it is made. */
    @FunctionalInterface
    public interface Making<T> {
        T make() throws Exception;
    }

    /** How a fixture is made of the value of one before it. */
    @FunctionalInterface
    public interface Mapping<A, T> {
        T make(A from) throws Exception;
    }

    /** How a fixture is made of the values of two before it. */
    @FunctionalInterface
    public interface Combining<A, B, T> {
        T make(A first, B second) throws Exception;
    }

    private final List<Fixture<?>> needs;
    private final Mapping<List<Object>, T> making;

    private Fixture(List<Fixture<?>> needs, Mapping<List<Object>, T> making) {
        this.needs = List.copyOf(needs);
        this.making = making;
    }

    /** A fixture made of nothing another one is. */
    public static <T> Fixture<T> of(Making<T> making) {
        return new Fixture<>(List.of(), ignored -> making.make());
    }

    /** A fixture made of this one's value. */
    @SuppressWarnings("unchecked")
    public <U> Fixture<U> map(Mapping<? super T, U> making) {
        return new Fixture<>(List.of(this), values -> making.make((T) values.getFirst()));
    }

    /** A fixture made of the values of two. */
    @SuppressWarnings("unchecked")
    public static <A, B, T> Fixture<T> combine(Fixture<A> first, Fixture<B> second,
                                               Combining<? super A, ? super B, T> making) {
        return new Fixture<>(List.of(first, second),
                values -> making.make((A) values.get(0), (B) values.get(1)));
    }

    /** A fixture made of the values of each of these, in their order. */
    @SuppressWarnings("unchecked")
    public static <A, T> Fixture<T> all(List<Fixture<A>> each, Mapping<List<A>, T> making) {
        return new Fixture<>(List.copyOf(each), values -> making.make((List<A>) (List<?>) values));
    }

    /**
     * What the plan running built, or what kept it from being built, thrown as it was thrown.
     * Neither builds nor waits; and is refused to a fixture's making, which is handed what it is
     * made of, so that one made of another says so and is built after it.
     */
    @SuppressWarnings("unchecked")
    public T get() throws Exception {
        if (Plan.BUILDING.get() != null) {
            throw new AssertionError("a fixture's making asked for another by get(): make it"
                    + " of that one with map, combine or all instead");
        }
        return (T) Plan.running().valueOf(this);
    }

    /**
     * Refuses to build {@code what} where a test of this module runs that does not say its point
     * is the building. Called where the tests' own helpers build, so that a way to one of them the
     * check of the bytecode does not follow, a call through an interface among them, is stopped
     * where it is taken.
     *
     * <p>Read off the stack, and not off what JUnit says is running: building is the plan's on a
     * thread the plan builds on, and a test's where a frame of what JUnit runs of a class of this
     * module is on the stack, a test, a method run around tests, a test class's constructor or a
     * class's static initializer. One that says building is its point, by its method or its class,
     * may; one that does not is refused. Where none is on the stack, as on a thread a test started
     * or for a test of another module reaching these helpers through the test jar, nothing is
     * refused here, and what is held is held by the check of the bytecode alone.
     */
    static void building(String what) {
        if (Plan.BUILDING.get() != null) {
            return;
        }
        String refused = WALKER.walk(frames -> {
            String started = null;
            for (StackWalker.StackFrame frame : frames.toList()) {
                Class<?> type = frame.getDeclaringClass();
                if (!OF_THIS_MODULE.get(type)) {
                    continue;
                }
                java.lang.reflect.Executable method = executable(frame);
                if (says(type) || (method != null
                        && method.isAnnotationPresent(BuildsInTheTest.class))) {
                    return null;
                }
                if (started == null && (method == null || startedByJUnit(method))) {
                    started = type.getSimpleName() + "." + frame.getMethodName();
                }
            }
            return started;
        });
        if (refused != null) {
            throw new AssertionError(refused + " builds " + what + " while it runs: declare it as"
                    + " a static Fixture of its class, or mark the test @BuildsInTheTest where"
                    + " building it is the test's point");
        }
    }

    private static final StackWalker WALKER =
            StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    /** Whether a class is one of this module's tests' classes, which are where this one is. */
    private static final ClassValue<Boolean> OF_THIS_MODULE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            // The JDK's own classes are loaded from no place a class of the tests is.
            ClassLoader loader = type.getClassLoader();
            return loader != null && loader != ClassLoader.getPlatformClassLoader()
                    && souther.bindings.Classes.of(type)
                    .equals(souther.bindings.Classes.of(Fixture.class));
        }
    };

    private static final java.util.Set<String> STARTED_BY_JUNIT = java.util.Set.of(
            "org.junit.jupiter.api.Test", "org.junit.jupiter.params.ParameterizedTest",
            "org.junit.jupiter.api.RepeatedTest", "org.junit.jupiter.api.TestFactory",
            "org.junit.jupiter.api.TestTemplate", "org.junit.jupiter.api.BeforeAll",
            "org.junit.jupiter.api.BeforeEach", "org.junit.jupiter.api.AfterEach",
            "org.junit.jupiter.api.AfterAll");

    /**
     * Whether JUnit runs {@code method}: a test, a method run around tests, or the constructor of a
     * class with any of those.
     */
    private static boolean startedByJUnit(java.lang.reflect.Executable method) {
        if (method instanceof java.lang.reflect.Constructor<?> made) {
            return java.util.Arrays.stream(made.getDeclaringClass().getDeclaredMethods())
                    .anyMatch(Fixture::startedByJUnit);
        }
        return java.util.Arrays.stream(method.getAnnotations())
                .anyMatch(it -> STARTED_BY_JUNIT.contains(it.annotationType().getName()));
    }

    /** Whether {@code type}, or a class it is nested in, says building is its tests' point. */
    private static boolean says(Class<?> type) {
        for (Class<?> at = type; at != null; at = at.getEnclosingClass()) {
            if (at.isAnnotationPresent(BuildsInTheTest.class)) {
                return true;
            }
        }
        return false;
    }

    /** The method or constructor a frame is of, or null for a class's static initializer. */
    private static java.lang.reflect.Executable executable(StackWalker.StackFrame frame) {
        Class<?>[] taking = frame.getMethodType().parameterArray();
        try {
            return switch (frame.getMethodName()) {
                case "<clinit>" -> null;
                case "<init>" -> frame.getDeclaringClass().getDeclaredConstructor(taking);
                default -> frame.getDeclaringClass().getDeclaredMethod(frame.getMethodName(),
                        taking);
            };
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A directory of its own for a fixture to build into, which the plan building it removes when
     * it ends: what a fixture builds is the plan's, and no test owns it to clean it up. Refused
     * anywhere but while a plan builds.
     */
    public static Path directory(String name) throws IOException {
        Plan plan = Plan.BUILDING.get();
        if (plan == null) {
            throw new IllegalStateException("a fixture's directory is made while a plan builds,"
                    + " and is the plan's; a test that builds for itself has a @TempDir");
        }
        return Files.createDirectory(
                plan.directory().resolve(name + "-" + plan.directories.getAndIncrement()));
    }

    /**
     * What one plan built: every fixture it was handed and every one those are made of, each once,
     * and each after what it is made of, and the directory it built into. All of it is the plan's:
     * a plan that ends closes each value a fixture's making answered that holds something open,
     * once however many fixtures answered it, and removes its directory. What such a value holds
     * inside it is its own to close, and a list of them is not closed for them.
     *
     * <p>One plan is asked at a time: the one started last of those running. A plan started inside
     * a test, as a test of what JUnit does with fixtures starts one, is asked until it ends, and
     * the one it was started in again after; so a test that starts one runs alone, which {@link
     * ATestThatChangesWhatTheWholeJvmSeesRunsAloneTest} holds it to, and no other test asks while
     * it does.
     */
    static final class Plan implements AutoCloseable {

        /** The plans running, the one asked on top. */
        private static final java.util.Deque<Plan> RUNNING = new java.util.ArrayDeque<>();

        /** The plan building on a thread of its own pool, and on no other thread. */
        private static final ThreadLocal<Plan> BUILDING = new ThreadLocal<>();

        private final Map<Fixture<?>, CompletableFuture<Object>> built = new IdentityHashMap<>();
        private final List<Fixture<?>> order = new ArrayList<>();
        private final AtomicInteger directories = new AtomicInteger();
        private boolean closed;
        private volatile Path directory;

        private Plan() {}

        /**
         * {@code declared} and everything it is made of, built at most {@code parallelism} at a
         * time, and finished by the time this answers. Not yet asked by any test: {@link #run}
         * makes it so.
         */
        static Plan built(Collection<Fixture<?>> declared, int parallelism) {
            Plan plan = new Plan();
            if (declared.isEmpty()) {
                return plan;
            }
            ExecutorService pool = Executors.newFixedThreadPool(parallelism, work -> {
                Thread thread = new Thread(() -> {
                    BUILDING.set(plan);
                    work.run();
                }, "fixture");
                thread.setDaemon(true);
                return thread;
            });
            try {
                for (Fixture<?> fixture : declared) {
                    plan.started(fixture, pool);
                }
                for (CompletableFuture<Object> each : plan.built.values()) {
                    try {
                        each.join();
                    } catch (CompletionException kept) {
                        // Kept for the tests that ask for it, and for nothing else.
                    }
                }
            } finally {
                pool.shutdown();
            }
            return plan;
        }

        /** This plan, asked by the tests running from now until it is closed. */
        Plan run() {
            synchronized (RUNNING) {
                RUNNING.push(this);
            }
            return this;
        }

        /** The plan the tests running ask, or a refusal where none is running. */
        private static Plan running() {
            synchronized (RUNNING) {
                Plan plan = RUNNING.peek();
                if (plan == null) {
                    throw new AssertionError("no plan is running, so nothing was built for one");
                }
                return plan;
            }
        }

        /**
         * {@code fixture} started once what it is made of is built. A fixture is only ever made of
         * ones that existed before it, so walking down what it needs ends.
         */
        private CompletableFuture<Object> started(Fixture<?> fixture, ExecutorService pool) {
            CompletableFuture<Object> already = built.get(fixture);
            if (already != null) {
                return already;
            }
            List<CompletableFuture<Object>> needs = new ArrayList<>();
            for (Fixture<?> need : fixture.needs) {
                needs.add(started(need, pool));
            }
            CompletableFuture<Object> made = CompletableFuture
                    .allOf(needs.toArray(CompletableFuture[]::new))
                    .thenApplyAsync(ignored -> {
                        List<Object> values = new ArrayList<>();
                        for (CompletableFuture<Object> need : needs) {
                            values.add(need.join());
                        }
                        try {
                            return fixture.making.make(values);
                        } catch (Exception thrown) {
                            throw new CompletionException(thrown);
                        }
                    }, pool);
            built.put(fixture, made);
            order.add(fixture);
            return made;
        }

        Object valueOf(Fixture<?> fixture) throws Exception {
            CompletableFuture<Object> made = built.get(fixture);
            if (made == null) {
                throw new AssertionError("a fixture the plan running does not declare, in a"
                        + " static field of a class it runs or in one such a fixture is made of");
            }
            if (!made.isDone()) {
                throw new AssertionError("a fixture still being built when a test asked for it");
            }
            try {
                return made.get();
            } catch (ExecutionException failed) {
                Throwable cause = failed.getCause();
                // What a fixture made of a failed one is told is what failed, as it was thrown.
                while (cause instanceof CompletionException && cause.getCause() != null) {
                    cause = cause.getCause();
                }
                switch (cause) {
                    case Exception it -> throw it;
                    case Error it -> throw it;
                    default -> throw new AssertionError(cause);
                }
            }
        }

        private synchronized Path directory() throws IOException {
            if (directory == null) {
                directory = Files.createTempDirectory("souther-fixtures");
            }
            return directory;
        }

        /**
         * Asked by no test from here on: each value a making answered that holds something open
         * is closed once, the last made first, and its directory removed. What failed to close is
         * said, after everything else has been closed.
         */
        @Override
        public void close() throws IOException {
            synchronized (RUNNING) {
                RUNNING.remove(this);
                if (closed) {
                    return;
                }
                closed = true;
            }
            List<Throwable> unclosed = new ArrayList<>();
            Set<AutoCloseable> closed =
                    java.util.Collections.newSetFromMap(new IdentityHashMap<>());
            for (Fixture<?> fixture : order.reversed()) {
                CompletableFuture<Object> made = built.get(fixture);
                if (made.isDone() && !made.isCompletedExceptionally()
                        && made.join() instanceof AutoCloseable open && closed.add(open)) {
                    try {
                        open.close();
                    } catch (Exception e) {
                        unclosed.add(e);
                    }
                }
            }
            Path held = directory;
            if (held != null) {
                try (var walked = Files.walk(held)) {
                    for (Path each : walked.sorted(Comparator.reverseOrder()).toList()) {
                        Files.deleteIfExists(each);
                    }
                }
            }
            if (!unclosed.isEmpty()) {
                IOException said = new IOException("values a plan made that did not close");
                unclosed.forEach(said::addSuppressed);
                throw said;
            }
        }
    }
}
