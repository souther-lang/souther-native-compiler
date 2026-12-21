package souther.nativecode;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A test, or every test of a class, whose point is what building does: a program the checker
 * refuses, what the driver or the command answers, what a link is held to. Such a test builds
 * while it runs, as it has to, and says why; every other builds nothing and asks of what its class
 * declared ({@link Fixture}). Held as the tests are written by
 * {@link EveryTestBuildsOnlyWhatItAsksOfTest}, and as they run by {@link Fixture#building}, each
 * for what it can see, which each says.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface BuildsInTheTest {

    /** What about building the test asks. */
    String value();
}
