package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherConfig;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/**
 * What a {@link Fixture} promises a test: built once for the plan, after what it is made of, and
 * read and never built by the test that asks; what failed to build reaches what was made of it
 * and nothing else; and nothing a plan was not handed, or another plan built, is answered.
 *
 * <p>Asked twice over. Of a plan this builds and asks directly, for how a plan builds; and of a
 * plan of tests a launcher runs here with {@link FixturesBuilt}, for what JUnit's side of it does:
 * which classes are built for, when, what each test is told, and what is let go of when the plan
 * ends. The classes that launcher runs are below, and run by nothing else.
 *
 * <p>Alone, since a plan started here is the one asked until it ends, by whatever test asks.
 */
@Isolated
class AFixtureIsBuiltBeforeTheTestsAndOnlyReadByThemTest {

    /** Declared by this class, so built by the plan this class runs in. */
    static final Fixture<String> OUTER = Fixture.of(() -> "outer");

    @Test
    void aFixtureIsBuiltOnceAndAfterWhatItIsMadeOf() throws Exception {
        AtomicInteger made = new AtomicInteger();
        Fixture<Integer> first = Fixture.of(made::incrementAndGet);
        Fixture<Integer> doubled = first.map(it -> it * 2);
        Fixture<Integer> summed = Fixture.combine(first, doubled, Integer::sum);
        Fixture<List<Integer>> every = Fixture.all(List.of(first, doubled, summed), it -> it);

        // One at a time, so that a fixture waiting on what it is made of would wait forever.
        try (Fixture.Plan plan = Fixture.Plan.built(List.of(every, summed), 1)) {
            assertThat(plan.valueOf(every)).isEqualTo(List.of(1, 2, 3));
            assertThat(plan.valueOf(first)).as("made of, and not declared itself").isEqualTo(1);
            assertThat(made).as("however many are made of it").hasValue(1);
        }
    }

    @Test
    void whatFailedReachesWhatIsMadeOfItAndNothingElse() throws Exception {
        IOException failed = new IOException("the driver refused it");
        Fixture<String> broken = Fixture.of(() -> {
            throw failed;
        });
        Fixture<String> madeOfIt = broken.map(it -> it + " and more");
        Fixture<String> apart = Fixture.of(() -> "built");

        try (Fixture.Plan plan = Fixture.Plan.built(List.of(madeOfIt, apart), 2)) {
            assertThatThrownBy(() -> plan.valueOf(madeOfIt)).isSameAs(failed);
            assertThatThrownBy(() -> plan.valueOf(broken)).isSameAs(failed);
            assertThat(plan.valueOf(apart)).isEqualTo("built");
        }
    }

    @Test
    void aFixtureThePlanWasNotHandedIsRefusedAndNotBuilt() throws Exception {
        AtomicInteger made = new AtomicInteger();
        Fixture<Integer> declared = Fixture.of(made::incrementAndGet);
        Fixture<Integer> undeclared = Fixture.of(made::incrementAndGet);

        try (Fixture.Plan plan = Fixture.Plan.built(List.of(declared), 1)) {
            assertThatThrownBy(() -> plan.valueOf(undeclared))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("the plan running does not declare");
            assertThat(made).hasValue(1);
        }
    }

    @Test
    void theClassesAPlanRunsAreBuiltForBeforeTheirTestsAndNoOtherIs() {
        Declaring.MADE.set(0);
        NotRun.MADE.set(0);

        TestExecutionSummary ran = launched(Declaring.class);

        assertThat(ran.getTestsSucceededCount()).isEqualTo(1);
        assertThat(Declaring.seen).as("what the test was handed, built before it ran").isEqualTo(1);
        assertThat(NotRun.MADE).as("a class the plan does not run").hasValue(0);
    }

    @Test
    void aPlanThatEndsClosesWhatItBuiltAndAnswersNoMore() {
        launched(Declaring.class);

        assertThat(Declaring.opened.closed).isTrue();
        // Refused by the plan this one was started in, or for want of any where it was the only.
        assertThatThrownBy(Declaring.COUNTED::get).isInstanceOf(AssertionError.class)
                .hasMessageMatching(".*(no plan is running|the plan running does not declare).*");
    }

    @Test
    void aPlanRunAgainBuildsItsOwnAndIsHandedNothingTheLastBuilt() {
        Declaring.MADE.set(0);

        launched(Declaring.class);
        Opened before = Declaring.opened;
        launched(Declaring.class);

        assertThat(Declaring.MADE).hasValue(2);
        assertThat(Declaring.seen).isEqualTo(2);
        assertThat(Declaring.opened).isNotSameAs(before);
    }

    @Test
    void whatFailedToBuildIsToldToTheTestThatAsksAndToNoOther() {
        TestExecutionSummary ran = launched(Failing.class);

        assertThat(ran.getTestsSucceededCount()).as("the test asking what built").isEqualTo(1);
        assertThat(ran.getFailures()).singleElement().satisfies(failure -> {
            assertThat(failure.getTestIdentifier().getDisplayName()).isEqualTo("asksTheBroken()");
            assertThat(failure.getException()).isInstanceOf(IOException.class)
                    .hasMessage("refused");
        });
    }

    @Test
    void aValueTwoFixturesAnswerIsClosedOnce() {
        Aliasing.OPEN_CLOSES.set(0);

        launched(Aliasing.class);

        assertThat(Aliasing.OPEN_CLOSES).hasValue(1);
    }

    @Test
    void aClassThatCannotBeLoadedLeavesTheOthersBuiltForWhateverItThrows() {
        Declaring.MADE.set(0);

        TestExecutionSummary ran = launched(Broken.class, BrokenByAnError.class, Declaring.class);

        assertThat(Declaring.MADE).hasValue(1);
        assertThat(ran.getTestsSucceededCount()).as("the class that loads").isEqualTo(1);
    }

    @Test
    void aPlanDeclaringNothingAnswersNothingThePlanItWasStartedInBuilt() {
        TestExecutionSummary ran = launched(NotDeclaring.class);

        assertThat(ran.getTestsSucceededCount()).as(ran.getFailures().toString()).isEqualTo(1);
    }

    @Test
    void aFixturesMakingIsRefusedAnotherByGet() throws Exception {
        Fixture<String> asking = Fixture.of(OUTER::get);

        try (Fixture.Plan plan = Fixture.Plan.built(List.of(asking), 1)) {
            assertThatThrownBy(() -> plan.valueOf(asking)).isInstanceOf(AssertionError.class)
                    .hasMessageContaining("with map, combine or all");
        }
    }

    @Test
    void aPlanClosedTwiceClosesWhatItMadeOnce() throws Exception {
        AtomicInteger closes = new AtomicInteger();
        Fixture<AutoCloseable> open = Fixture.of(() -> closes::incrementAndGet);
        Fixture.Plan plan = Fixture.Plan.built(List.of(open), 1);

        plan.close();
        plan.close();

        assertThat(closes).hasValue(1);
    }

    @Test
    void aTestThatBuildsWithoutSayingSoIsStoppedWhereItDoesIt() {
        assertThatThrownBy(() -> Fixture.building("a checked program"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("aTestThatBuildsWithoutSayingSoIsStoppedWhereItDoesIt")
                .hasMessageContaining("@BuildsInTheTest");
    }

    @Test
    @BuildsInTheTest("that a test saying so may build")
    void aTestSayingSoMayBuild() {
        assertThat(Checked.of(List.of("module said")).modules()).hasSize(1);
    }

    @Test
    void aPlanBuildsOnItsOwnThreadsWhateverTheTestAskingIt() throws Exception {
        Fixture<Integer> building = Fixture.of(() -> {
            Fixture.building("a checked program");
            return 1;
        });

        try (Fixture.Plan plan = Fixture.Plan.built(List.of(building), 1)) {
            assertThat(plan.valueOf(building)).isEqualTo(1);
        }
    }

    /** {@code types}' tests, run as a plan of their own with fixtures built as surefire's are. */
    private static TestExecutionSummary launched(Class<?>... types) {
        Launcher launcher = LauncherFactory.create(LauncherConfig.builder()
                .enableTestExecutionListenerAutoRegistration(false)
                .addTestExecutionListeners(new FixturesBuilt())
                .build());
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(java.util.Arrays.stream(types)
                        .map(it -> selectClass(it)).toList()).build();
        SummaryGeneratingListener summary = new SummaryGeneratingListener();
        launcher.execute(request, summary);
        return summary.getSummary();
    }

    /** Something a fixture holds open, which its plan closes. */
    static final class Opened implements AutoCloseable {
        volatile boolean closed;

        @Override
        public void close() {
            closed = true;
        }
    }

    /** A class a plan runs, declaring what its one test reads. */
    static final class Declaring {
        static final AtomicInteger MADE = new AtomicInteger();
        static final Fixture<Integer> COUNTED = Fixture.of(MADE::incrementAndGet);
        static final Fixture<Opened> OPEN = Fixture.of(Opened::new);
        static volatile Integer seen;
        static volatile Opened opened;

        @Test
        void asks() throws Exception {
            seen = COUNTED.get();
            opened = OPEN.get();
        }
    }

    /** A class no plan here runs, whose fixture is therefore never built. */
    static final class NotRun {
        static final AtomicInteger MADE = new AtomicInteger();
        static final Fixture<Integer> COUNTED = Fixture.of(MADE::incrementAndGet);

        @Test
        void asks() throws Exception {
            COUNTED.get();
        }
    }

    /** A class two of whose fixtures answer one value that holds something open. */
    static final class Aliasing {
        static final AtomicInteger OPEN_CLOSES = new AtomicInteger();
        static final Fixture<AutoCloseable> OPEN = Fixture.of(() -> OPEN_CLOSES::incrementAndGet);
        static final Fixture<AutoCloseable> ALIAS = OPEN.map(it -> it);

        @Test
        void asks() throws Exception {
            assertThat(ALIAS.get()).isSameAs(OPEN.get());
        }
    }

    /** A class whose static initializer throws an error, which the JVM hands on as it is. */
    static final class BrokenByAnError {
        static final Fixture<String> NEVER = Fixture.of(() -> "never");

        static {
            if (NEVER != null) {
                throw new AssertionError("a class whose initializer fails an assertion");
            }
        }

        @Test
        void asks() throws Exception {
            NEVER.get();
        }
    }

    /** A class declaring nothing, asking for what the class this one is run from declares. */
    static final class NotDeclaring {

        @Test
        void asks() {
            assertThatThrownBy(OUTER::get).isInstanceOf(AssertionError.class)
                    .hasMessageContaining("the plan running does not declare");
        }
    }

    /** A class whose static initializer fails, which a plan reads the fixtures of. */
    static final class Broken {
        static final Fixture<String> NEVER = Fixture.of(() -> "never");

        static {
            if (NEVER != null) {
                throw new IllegalStateException("a class that cannot be loaded");
            }
        }

        @Test
        void asks() throws Exception {
            NEVER.get();
        }
    }

    /** A class one of whose fixtures fails to build. */
    static final class Failing {
        static final Fixture<String> BROKEN = Fixture.of(() -> {
            throw new IOException("refused");
        });
        static final Fixture<String> APART = Fixture.of(() -> "built");

        @Test
        void asksTheBroken() throws Exception {
            BROKEN.get();
        }

        @Test
        void asksWhatBuilt() throws Exception {
            assertThat(APART.get()).isEqualTo("built");
        }
    }
}
