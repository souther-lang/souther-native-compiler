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
import java.util.concurrent.ConcurrentHashMap;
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
 * #map}, {@link #combine} and {@link #all} make one of others, and what making it is handed is their
 * values. A fixture is never made of one it could only reach by asking for it, so nothing waits on
 * another while it is being built, and none can be built of itself.
 *
 * <p>{@link #get} builds nothing and waits for nothing: it is what the plan running built, or what
 * kept it from being built, thrown to the test asking, or a refusal where no plan running declared
 * it. A test whose point is the building does that itself and says so ({@link BuildsInTheTest}),
 * which {@link EveryTestBuildsOnlyWhatItAsksOfTest} holds every test to.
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
     * What the plan running that declared this built, or what kept it from being built, thrown as
     * it was thrown. Neither builds nor waits.
     */
    @SuppressWarnings("unchecked")
    public T get() throws Exception {
        return (T) Plan.holding(this).valueOf(this);
    }

    /**
     * How many times {@code what} was counted while the plan running that declared {@code in} was
     * building: for a test holding a build to happening once, however many fixtures ask for it.
     * What a plan counted is its own, and starts at nought.
     */
    public static int counted(Fixture<?> in, String what) {
        return Plan.holding(in).counted(what);
    }

    /**
     * Counts {@code what} once for the plan building on this thread, and for nothing where no plan
     * is building on it: a test that builds for itself is asking about that build, and counts it
     * itself if it needs to.
     */
    static void count(String what) {
        Plan plan = Plan.BUILDING.get();
        if (plan != null) {
            plan.counts.computeIfAbsent(what, it -> new AtomicInteger()).incrementAndGet();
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
     * and each after what it is made of; what it counted while it built; and the directory it
     * built into. All of it is the plan's, and none of it another's: a plan that ends closes every
     * value it made that holds something open, and removes its directory.
     *
     * <p>Plans run beside each other where each declares fixtures of its own, as a plan a test
     * launches for itself does. A fixture two plans running declare is asked of neither, rather
     * than of whichever happened to be found.
     */
    static final class Plan implements AutoCloseable {

        /** Every plan whose tests are running, which {@link Fixture#get} asks. */
        private static final Set<Plan> RUNNING = ConcurrentHashMap.newKeySet();

        /** The plan building on a thread of its own pool, and on no other thread. */
        private static final ThreadLocal<Plan> BUILDING = new ThreadLocal<>();

        private final Map<Fixture<?>, CompletableFuture<Object>> built = new IdentityHashMap<>();
        private final List<Fixture<?>> order = new ArrayList<>();
        private final Map<String, AtomicInteger> counts = new ConcurrentHashMap<>();
        private final AtomicInteger directories = new AtomicInteger();
        private volatile Path directory;

        private Plan() {}

        /**
         * {@code declared} and everything it is made of, built at most {@code parallelism} at a
         * time, and finished by the time this answers. Not yet asked by any test: {@link #run}
         * makes it so.
         */
        static Plan built(Collection<Fixture<?>> declared, int parallelism) {
            Plan plan = new Plan();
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
            RUNNING.add(this);
            return this;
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

        /** The one plan running that declares {@code fixture}, or a refusal saying why there is none. */
        private static Plan holding(Fixture<?> fixture) {
            List<Plan> holding = RUNNING.stream().filter(it -> it.built.containsKey(fixture))
                    .toList();
            if (holding.size() == 1) {
                return holding.getFirst();
            }
            throw new AssertionError(holding.isEmpty()
                    ? "a fixture no plan running declares, in a static field of a class it runs or"
                            + " in one such a fixture is made of"
                    : "a fixture " + holding.size() + " plans running declare, so that neither is"
                            + " the one asked");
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

        int counted(String what) {
            AtomicInteger count = counts.get(what);
            return count == null ? 0 : count.get();
        }

        private synchronized Path directory() throws IOException {
            if (directory == null) {
                directory = Files.createTempDirectory("souther-fixtures");
            }
            return directory;
        }

        /**
         * Asked by no test from here on: every value it made that holds something open is closed,
         * the last made first, and its directory removed. What failed to close is said, after
         * everything else has been closed.
         */
        @Override
        public void close() throws IOException {
            RUNNING.remove(this);
            List<Throwable> unclosed = new ArrayList<>();
            for (Fixture<?> fixture : order.reversed()) {
                CompletableFuture<Object> made = built.get(fixture);
                if (made.isDone() && !made.isCompletedExceptionally()
                        && made.join() instanceof AutoCloseable open) {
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
