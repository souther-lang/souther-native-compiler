package souther.nativecode;

import souther.compiler.abort.AbortKind;
import souther.compiler.observe.ObservedValue;

/**
 * What a native run came to: a value, or the reason it ended without one.
 *
 * <p>Two cases and not the {@code Optional<ObservedValue>} this replaces, because issue #9 is
 * exactly the difference between them: a native run used to be able to say only that no value came
 * back, and now it says which {@link AbortKind} the language itself ended it for. A process that
 * failed on its own account — a symbol the harness would not link, a signal neither case here
 * means — is neither of these; it is a harness failure, and {@link Running} throws rather than
 * answering one of these for it, the same way it always refused to call that a {@code Optional}
 * held.
 */
sealed interface RunOutcome {

    record Answered(ObservedValue value) implements RunOutcome {}

    record Aborted(AbortKind kind) implements RunOutcome {}

    /**
     * A stand-in the row states was asked for what the row states nothing about, which is neither
     * an answer nor a reason the language ends a computation for: upstream reports it as the row's
     * fake resolution failing (`AFakeHadNoOutputForAnInput`), and so does this.
     */
    record StoodInForNothing() implements RunOutcome {}

    /**
     * The run had no room to work out or write an answer the language owes, which is neither an
     * answer nor a reason the language ends a computation for: the native run's own shortage
     * ({@code souther_native_abi::RUN_NO_ROOM}), which the JVM, with no such limit, never comes to.
     */
    record RanOutOfRoom() implements RunOutcome {}
}
