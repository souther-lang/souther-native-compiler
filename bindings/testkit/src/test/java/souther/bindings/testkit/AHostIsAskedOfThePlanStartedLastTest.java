package souther.bindings.testkit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import souther.bindings.BindingInput;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A host is asked of the plan started last, as a fixture is, and of no other: a plan started while
 * another runs builds nothing and refuses each host it declares, and a plan that declares no host
 * answers none, rather than what the plan it was started in built.
 *
 * <p>The plan this runs in is running, so every plan started here is started inside it. Alone,
 * since the plans running are what every class in the JVM asks.
 */
@Isolated
class AHostIsAskedOfThePlanStartedLastTest {

    /** A suite that builds nothing, since nothing here is built. */
    private static final HostSuite SUITE = new HostSuite() {
        @Override
        protected void generate(BindingInput input, Path into, String name) {}

        @Override
        protected void check(Path root) {}

        @Override
        protected Path build(Path into, List<Host> hosts) {
            return into;
        }
    };

    @Test
    void aPlanStartedInsideAnotherIsRefusedAndOneDeclaringNothingAnswersNothing() {
        HostSuite.Scenario host = SUITE.scenario("main",
                into -> new HostSuite.Prepared(List.of(), List.of()));

        HostSuite.started(Map.of(SUITE, Map.of(host, "host")));
        try {
            assertThatThrownBy(() -> HostSuite.ran(host)).isInstanceOf(AssertionError.class)
                    .hasMessageContaining("a plan started while another runs");

            HostSuite.started(Map.of());
            try {
                assertThatThrownBy(() -> HostSuite.ran(host)).isInstanceOf(AssertionError.class)
                        .hasMessageContaining("no static field");
            } finally {
                HostSuite.ended();
            }
        } finally {
            HostSuite.ended();
        }
    }
}
