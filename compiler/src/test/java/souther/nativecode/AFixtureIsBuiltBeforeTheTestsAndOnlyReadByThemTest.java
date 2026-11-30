package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a {@link Fixture} promises a test: built once for the plan, after what it is made of, and
 * read and never built by the test that asks; what failed to build reaches what was made of it
 * and nothing else; and nothing a plan was not handed, or another plan built, is answered.
 *
 * <p>Each plan here is built by the test and asked directly, so what is held is the plan and not
 * the one {@link FixturesBuilt} built for the tests running beside it.
 */
class AFixtureIsBuiltBeforeTheTestsAndOnlyReadByThemTest {

    @Test
    void aFixtureIsBuiltOnceAndAfterWhatItIsMadeOf() throws Exception {
        AtomicInteger made = new AtomicInteger();
        Fixture<Integer> first = Fixture.of(made::incrementAndGet);
        Fixture<Integer> doubled = first.map(it -> it * 2);
        Fixture<Integer> summed = Fixture.combine(first, doubled, Integer::sum);
        Fixture<List<Integer>> every = Fixture.all(List.of(first, doubled, summed), it -> it);

        // One at a time, so that a fixture waiting on what it is made of would wait forever.
        Fixture.Plan plan = Fixture.Plan.built(List.of(every, summed), 1);

        assertThat(plan.valueOf(every)).isEqualTo(List.of(1, 2, 3));
        assertThat(plan.valueOf(first)).as("made of, and not declared itself").isEqualTo(1);
        assertThat(made).as("however many are made of it").hasValue(1);
    }

    @Test
    void whatFailedReachesWhatIsMadeOfItAndNothingElse() throws Exception {
        IOException failed = new IOException("the driver refused it");
        Fixture<String> broken = Fixture.of(() -> {
            throw failed;
        });
        Fixture<String> madeOfIt = broken.map(it -> it + " and more");
        Fixture<String> apart = Fixture.of(() -> "built");

        Fixture.Plan plan = Fixture.Plan.built(List.of(madeOfIt, apart), 2);

        assertThatThrownBy(() -> plan.valueOf(madeOfIt)).isSameAs(failed);
        assertThatThrownBy(() -> plan.valueOf(broken)).isSameAs(failed);
        assertThat(plan.valueOf(apart)).isEqualTo("built");
    }

    @Test
    void aFixtureThePlanWasNotHandedIsRefusedAndNotBuilt() throws Exception {
        AtomicInteger made = new AtomicInteger();
        Fixture<Integer> declared = Fixture.of(made::incrementAndGet);
        Fixture<Integer> undeclared = Fixture.of(made::incrementAndGet);

        Fixture.Plan plan = Fixture.Plan.built(List.of(declared), 1);

        assertThatThrownBy(() -> plan.valueOf(undeclared))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("no static field");
        assertThat(made).hasValue(1);
    }

    @Test
    void whatOnePlanBuiltIsNotAnothers() throws Exception {
        AtomicInteger made = new AtomicInteger();
        Fixture<Integer> counted = Fixture.of(made::incrementAndGet);

        Fixture.Plan earlier = Fixture.Plan.built(List.of(counted), 1);
        Fixture.Plan later = Fixture.Plan.built(List.of(counted), 1);
        Fixture.Plan without = Fixture.Plan.built(List.of(), 1);

        assertThat(earlier.valueOf(counted)).isEqualTo(1);
        assertThat(later.valueOf(counted)).isEqualTo(2);
        assertThatThrownBy(() -> without.valueOf(counted)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aTestThatBuildsWhatItShouldHaveDeclaredIsStoppedWhereItDoesIt() {
        assertThatThrownBy(() -> Fixture.notInATest("a checked program"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("aTestThatBuildsWhatItShouldHaveDeclaredIsStoppedWhereItDoesIt")
                .hasMessageContaining("@BuildsInTheTest");
    }

    @Test
    @BuildsInTheTest("that a test saying so may build")
    void aTestWhosePointIsBuildingMayBuild() {
        Fixture.notInATest("a checked program");
    }
}
