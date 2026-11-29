package souther.nativecode;

import org.jspecify.annotations.Nullable;
import souther.compiler.command.Why;

import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * What a step that acquires several things holds until it has acquired them all: a copy of a jar, a
 * class loader, a directory being written. Each is released on every way out of the step, whatever
 * was thrown, and only a step that finishes hands them on ({@link #handOver}), after which it holds
 * nothing.
 *
 * <p>Releasing in a {@code catch} names the throwables it releases on, and whatever it did not name,
 * an {@link Error} from someone else's code or a type added later, left what was acquired behind.
 * So a step that acquires is written as {@code try (Holding held = new Holding()) { ... }}, and never
 * releases in a {@code catch}.
 *
 * <p>Letting go is never part of what a step answers, and there are two kinds of step. One that
 * acquires for whoever comes after hands over when it finishes and holds nothing by then, so what
 * it could not let go of is only ever thrown beside the failure it was letting go for. One that
 * answers while it still holds what was only its own to use, a temporary file, a directory
 * something was handed over in, says what it could not let go of ({@link #saying}) and answers
 * what it was going to. A step of the first kind that finishes still holding something would have
 * a file that did not delete take the place of its answer, so each hands over where it finishes.
 */
final class Holding implements AutoCloseable {

    /** How one thing held is let go of. */
    @FunctionalInterface
    interface Release {
        void release() throws Exception;
    }

    private final Deque<Release> held = new ArrayDeque<>();

    /** Where a failure to let go is said in place of thrown, or null where it is thrown. */
    private final @Nullable PrintStream said;

    Holding() {
        this.said = null;
    }

    private Holding(PrintStream said) {
        this.said = said;
    }

    /**
     * A holding for a step that answers while it still holds something: what could not be let go
     * of is said on {@code problems} and thrown nowhere. By the time such a step lets go, what it
     * answers is decided and what it wrote is written, and a directory that would not delete
     * changes neither; thrown, it would take the place of the answer, or of the reason there is
     * none.
     */
    static Holding saying(PrintStream problems) {
        return new Holding(problems);
    }

    /** Holds what {@code release} lets go of, until the step ends or hands it on. */
    <T> T hold(T acquired, Release release) {
        held.push(release);
        return acquired;
    }

    /** Hands on everything held: the step finished, and what it acquired is its result's now. */
    void handOver() {
        held.clear();
    }

    /**
     * Lets go of everything still held, the last acquired first. A failure to let go of one does not
     * stop the others, and is thrown once they are all let go of: added to what the step threw, where
     * it threw.
     */
    @Override
    public void close() throws IOException {
        IOException failed = null;
        while (!held.isEmpty()) {
            try {
                held.pop().release();
            } catch (Exception e) {
                if (failed == null) {
                    failed = new IOException("could not let go of what a step held: "
                            + Why.of(e), e);
                } else {
                    failed.addSuppressed(e);
                }
            }
        }
        if (failed == null) {
            return;
        }
        if (said == null) {
            throw failed;
        }
        // Said whole: what else could not be let go of is suppressed in the first one's favour.
        said.println(Why.of(failed));
    }
}
