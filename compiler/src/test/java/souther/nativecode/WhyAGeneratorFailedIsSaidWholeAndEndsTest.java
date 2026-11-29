package souther.nativecode;

import org.junit.jupiter.api.Test;
import souther.bindings.NotBindable;

import java.util.ServiceConfigurationError;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a generator's jar threw is said whole, with everything that caused it ({@code Why.whole}),
 * as the jar's failure. And two things are not the jar's failure however they arrive, as they
 * were thrown or wrapped by the lookup that made the generator: a refusal, and the JVM's own end.
 */
class WhyAGeneratorFailedIsSaidWholeAndEndsTest {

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
