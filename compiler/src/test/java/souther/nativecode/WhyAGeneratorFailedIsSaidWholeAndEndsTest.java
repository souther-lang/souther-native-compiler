package souther.nativecode;

import org.junit.jupiter.api.Test;
import souther.bindings.NotBindable;

import java.util.ServiceConfigurationError;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a generator's jar threw is said with everything that caused it, in one line, and saying it
 * ends whatever the jar's code made of the causes. And two things are not the jar's failure
 * however they arrive, as they were thrown or wrapped by the lookup that made the generator: a
 * refusal, and the JVM's own end.
 */
class WhyAGeneratorFailedIsSaidWholeAndEndsTest {

    @Test
    void everyCauseIsSaidInTheOrderItCaused() {
        Throwable thrown = new IllegalStateException("outer",
                new IllegalArgumentException("middle", new ArithmeticException("inner")));

        assertThat(GeneratorFailed.whole(thrown)).isEqualTo(
                "java.lang.IllegalStateException: outer: java.lang.IllegalArgumentException: middle:"
                        + " java.lang.ArithmeticException: inner");
    }

    /** A cause is whatever someone's code set it to, and two that name each other never end. */
    @Test
    void causesThatNameEachOtherAreSaidOnceEach() {
        IllegalStateException first = new IllegalStateException("first");
        IllegalStateException second = new IllegalStateException("second");
        first.initCause(second);
        second.initCause(first);

        assertThat(GeneratorFailed.whole(first)).isEqualTo(
                "java.lang.IllegalStateException: first: java.lang.IllegalStateException: second:"
                        + " caused by what is already said");
    }

    @Test
    void theJvmsOwnEndIsNotAGeneratorsFailureAsItWasThrownOrWrapped() {
        StackOverflowError end = new StackOverflowError("no stack left");

        assertThatThrownBy(() -> GeneratorFailed.asking("the generator", () -> {
            throw end;
        })).isSameAs(end);
        assertThatThrownBy(() -> GeneratorFailed.asking("the generator", () -> {
            throw new ServiceConfigurationError("could not be instantiated", end);
        })).isSameAs(end);
    }

    @Test
    void aRefusalIsThatRefusalAsItWasThrownOrWrapped() {
        NotBindable refusal = new NotBindable("not that namespace");

        assertThatThrownBy(() -> GeneratorFailed.asking("the generator", () -> {
            throw new ServiceConfigurationError("could not be instantiated", refusal);
        })).isSameAs(refusal);
    }

    @Test
    void anythingElseIsTheGeneratorsFailure() {
        assertThatThrownBy(() -> GeneratorFailed.asking("the generator", () -> {
            throw new AssertionError("its own bug");
        })).isInstanceOf(GeneratorFailed.class).hasMessage(
                "the generator failed, and wrote nothing: java.lang.AssertionError: its own bug");
    }
}
