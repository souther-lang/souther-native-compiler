package souther.nativecode;

import jdk.jfr.Category;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Where the tests' time goes, as JFR events: one for each stage a program is built and run
 * through, and one for each test, on the thread that ran it. Nothing is recorded unless a recording
 * is started, which {@code -Dsouther.measure=-XX:StartFlightRecording=filename=<file>} passes to
 * the test JVM; then a stage inside a test's span on its thread is what that test paid for.
 *
 * <p>A JFR timeline and not a wall clock, because the tests run at once: a test's time says how
 * long it waited, and the stages under it say on what (#181).
 */
public final class Measured {

    private Measured() {}

    @Name("souther.Fixture")
    @Label("Fixture stage")
    @Category("Souther")
    static final class Stage extends Event {
        @Label("Stage")
        String stage;
    }

    @Name("souther.Test")
    @Label("Test")
    @Category("Souther")
    static final class Test extends Event {
        @Label("Test")
        String test;
        @Label("Class")
        String type;
    }

    /** What building or running a stage answers, which may fail as a process does. */
    interface Work<V> {
        V run() throws IOException, InterruptedException;
    }

    /** {@code work}, recorded as {@code stage}. */
    static <V> V stage(String stage, Work<V> work) throws IOException, InterruptedException {
        Stage event = new Stage();
        event.begin();
        try {
            return work.run();
        } finally {
            event.stage = stage;
            event.commit();
        }
    }

    /** The same, for work that throws nothing checked. */
    static <V> V quietly(String stage, Supplier<V> work) {
        Stage event = new Stage();
        event.begin();
        try {
            return work.get();
        } finally {
            event.stage = stage;
            event.commit();
        }
    }

    /**
     * Begins an event as a test starts and commits it as the test finishes, both on the thread
     * that runs it, which is where the stages it pays for are recorded.
     */
    public static final class Tests implements TestExecutionListener {
        private final Map<String, Test> running = new ConcurrentHashMap<>();

        @Override
        public void executionStarted(TestIdentifier identifier) {
            if (identifier.isTest()) {
                Test event = new Test();
                event.begin();
                running.put(identifier.getUniqueId(), event);
            }
        }

        @Override
        public void executionFinished(TestIdentifier identifier, TestExecutionResult result) {
            Test event = running.remove(identifier.getUniqueId());
            if (event != null) {
                event.test = identifier.getDisplayName();
                event.type = identifier.getUniqueId().replaceAll(".*\\[class:([^\\]]*)\\].*", "$1");
                event.commit();
            }
        }
    }
}
