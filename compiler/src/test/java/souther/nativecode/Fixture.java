package souther.nativecode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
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
 * #map} and {@link #combine} make one of others, and what making it is handed is their values. A
 * fixture is never made of one it could only reach by asking for it, so nothing waits on another
 * while it is being built, and none can be built of itself.
 *
 * <p>{@link #get} builds nothing and waits for nothing: it is what was built for this plan, or what
 * kept it from being built, thrown to the test asking, or a refusal where nothing declared it. A
 * test whose point is the building does that itself and says so ({@link BuildsInTheTest}).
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
     * What was built for the plan running, or what kept it from being built, thrown as it was
     * thrown. Neither builds nor waits.
     */
    @SuppressWarnings("unchecked")
    public T get() throws Exception {
        Plan plan = Plan.running;
        if (plan == null) {
            throw new AssertionError("no plan is running, so nothing was built for one");
        }
        return (T) plan.valueOf(this);
    }

    /**
     * A directory of its own for a fixture to build into, removed when the JVM stops: what a
     * fixture builds is the plan's, and no test owns it to clean it up.
     */
    public static Path directory(String name) throws IOException {
        return Files.createDirectory(
                Directories.ROOT.resolve(name + "-" + Directories.NUMBER.getAndIncrement()));
    }

    /** Where {@link #directory} makes them, made once and removed with all it holds. */
    private static final class Directories {

        static final AtomicInteger NUMBER =
                new AtomicInteger();

        static final Path ROOT = root();

        private static Path root() {
            try {
                Path root = Files.createTempDirectory("souther-fixtures");
                Runtime.getRuntime().addShutdownHook(new Thread(() -> removed(root)));
                return root;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private static void removed(Path root) {
            try (var walked = Files.walk(root)) {
                for (Path each : walked.sorted(Comparator.reverseOrder())
                        .toList()) {
                    Files.deleteIfExists(each);
                }
            } catch (IOException e) {
                // Left for the operating system's own temporary cleanup.
            }
        }
    }

    /**
     * What one plan built: every fixture it was handed and every one those are made of, each once,
     * and each after what it is made of. A value or a failure of one plan is never another's.
     */
    static final class Plan {

        /** The plan the tests running now ask, set by {@link FixturesBuilt} for as long as it runs. */
        static volatile Plan running;

        private final Map<Fixture<?>, CompletableFuture<Object>> built;

        private Plan(Map<Fixture<?>, CompletableFuture<Object>> built) {
            this.built = built;
        }

        /**
         * {@code declared} and everything it is made of, built at most {@code parallelism} at a
         * time, and finished by the time this answers.
         */
        static Plan built(Collection<Fixture<?>> declared, int parallelism) {
            Map<Fixture<?>, CompletableFuture<Object>> built = new IdentityHashMap<>();
            ExecutorService pool = Executors.newFixedThreadPool(parallelism, work -> {
                Thread thread = new Thread(work, "fixture");
                thread.setDaemon(true);
                return thread;
            });
            try {
                for (Fixture<?> fixture : declared) {
                    started(fixture, built, pool);
                }
                for (CompletableFuture<Object> each : built.values()) {
                    try {
                        each.join();
                    } catch (CompletionException kept) {
                        // Kept for the tests that ask for it, and for nothing else.
                    }
                }
            } finally {
                pool.shutdown();
            }
            return new Plan(built);
        }

        /**
         * {@code fixture} started once what it is made of is built. A fixture is only ever made of
         * ones that existed before it, so walking down what it needs ends.
         */
        private static CompletableFuture<Object> started(
                Fixture<?> fixture, Map<Fixture<?>, CompletableFuture<Object>> built,
                ExecutorService pool) {
            CompletableFuture<Object> already = built.get(fixture);
            if (already != null) {
                return already;
            }
            List<CompletableFuture<Object>> needs = new ArrayList<>();
            for (Fixture<?> need : fixture.needs) {
                needs.add(started(need, built, pool));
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
            return made;
        }

        Object valueOf(Fixture<?> fixture) throws Exception {
            CompletableFuture<Object> made = built.get(fixture);
            if (made == null) {
                throw new AssertionError("a fixture no static field of a class in this plan"
                        + " declares, and none it declares is made of");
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
    }

    /**
     * Refuses to build {@code what} where a test of this module is running that does not say its
     * point is the building ({@link BuildsInTheTest}). Called by everything here that builds, so a
     * test that builds what it should have declared fails where it does it, rather than going on
     * paying for it.
     */
    static void notInATest(String what) {
        Deque<Underway> underway = UNDERWAY.get();
        Underway innermost = underway.peek();
        if (innermost != null && !innermost.building()) {
            throw new AssertionError(innermost.name() + " builds " + what + " while it runs:"
                    + " declare it as a static Fixture of its class, or mark the test"
                    + " @BuildsInTheTest where building it is the test's point");
        }
    }

    /** What is running on a thread of the plan: a test or a class, and whether it may build. */
    record Underway(String name, boolean building) {}

    /** Kept by {@link FixturesBuilt} as a class or a test starts and finishes on this thread. */
    static final ThreadLocal<Deque<Underway>> UNDERWAY = ThreadLocal.withInitial(ArrayDeque::new);
}
