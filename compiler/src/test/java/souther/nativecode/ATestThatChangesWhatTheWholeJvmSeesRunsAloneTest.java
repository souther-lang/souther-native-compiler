package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import souther.bindings.Classes;

import java.lang.classfile.ClassModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test classes run at once (the surefire configuration in the root pom), so a test of this module
 * that changes what every class in the JVM sees runs with nothing beside it, which its class says
 * with {@code @Isolated}: one that sets or clears a system property, reads the temporary directory
 * every process shares, or launches a plan of tests, whose fixtures are the ones every test asks
 * until it ends. Held through whatever it is reached by, a helper or a helper's helper, a lambda,
 * a fixture's making ({@link Reaching}).
 *
 * <p>Without this, the class added next that clears a property would pass alone and fail some runs
 * in CI, when another class happened to read the property in between. Each module's tests run in a
 * JVM of their own, and this holds this module's; the others' change nothing every class sees.
 */
class ATestThatChangesWhatTheWholeJvmSeesRunsAloneTest {

    /** The classes this module's tests were compiled to, read before the tests. */
    private static final Fixture<Map<String, ClassModel>> TESTS =
            Fixture.of(() -> Reaching.classes(Classes.of(Reaching.class)));

    private static final Reaching.Sought A_CHANGE = (before, owner, name, descriptor) ->
            (owner.equals("java/lang/System")
                    && (name.equals("setProperty") || name.equals("clearProperty")
                    || (name.equals("getProperty") && before instanceof ConstantInstruction read
                    && "java.io.tmpdir".equals(read.constantValue()))))
                    || owner.equals("org/junit/platform/launcher/core/LauncherFactory");

    @Test
    void everyTestThatChangesWhatTheJvmSeesRunsAlone() throws Exception {
        assertThat(Reaching.reached(TESTS.get(), A_CHANGE,
                Isolated.class, false))
                .as("tests that change what the JVM sees, by the way they do, not @Isolated")
                .isEmpty();
    }

    /** What this holds is there to be found: the classes that run alone are found changing it. */
    @Test
    void theTestsThatRunAloneAreFoundChangingIt() throws Exception {
        assertThat(Reaching.reached(TESTS.get(), A_CHANGE,
                Deprecated.class, false).keySet())
                .anyMatch(it -> it.startsWith("souther/nativecode/AFixtureIsBuiltBefore"))
                .anyMatch(it -> it.startsWith("souther/nativecode/TheCommandFindsABinding"));
    }
}
