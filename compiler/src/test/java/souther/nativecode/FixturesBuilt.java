package souther.nativecode;

import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Builds every {@link Fixture} a static field of a class about to run declares, and everything
 * those are made of, before any test of the plan starts, and closes what was built when the plan
 * ends. A class that is not about to run has nothing built for it.
 *
 * <p>One plan of fixtures for each plan of tests, and only for as long as it runs: what a plan
 * built and started is let go of with it, so a plan launched again in the same JVM, or inside a
 * test of another, builds its own. What fails to be let go of is said as JUnit says what a
 * listener threw, as a warning of the run, since no test is left to be told.
 *
 * <p>A class whose static initializer fails has nothing built for it, and is told why as JUnit
 * loads it to run its tests; the fixtures of every other class are built all the same.
 */
public final class FixturesBuilt implements TestExecutionListener {

    private final Map<TestPlan, Fixture.Plan> plans = new ConcurrentHashMap<>();

    @Override
    public void testPlanExecutionStarted(TestPlan plan) {
        Set<Fixture<?>> declared = new LinkedHashSet<>();
        for (Class<?> type : classes(plan)) {
            try {
                declared.addAll(declaredBy(type));
            } catch (VirtualMachineError failed) {
                throw failed;
            } catch (Throwable failed) {
                // A class whose static initializer fails, whatever it throws, has nothing built
                // for it, and is told why when JUnit loads it to run its tests; every other class
                // is built for as ever. The JVM failing is the JVM's, and not a class's.
            }
        }
        // Every plan is asked while it runs, one that declares nothing among them: what it was not
        // handed is refused, and not answered by the plan it was started in.
        plans.put(plan, Fixture.Plan.built(declared,
                Runtime.getRuntime().availableProcessors()).run());
    }

    /** The fixtures {@code type}'s static fields hold, which reading initializes it. */
    private static List<Fixture<?>> declaredBy(Class<?> type) {
        List<Fixture<?>> declared = new ArrayList<>();
        for (Field field : type.getDeclaredFields()) {
            if (field.getType() != Fixture.class || !Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            try {
                declared.add(Objects.requireNonNull((Fixture<?>) field.get(null),
                        () -> type.getName() + "." + field.getName() + " declares nothing"));
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        return declared;
    }

    @Override
    public void testPlanExecutionFinished(TestPlan plan) {
        Fixture.Plan built = plans.remove(plan);
        if (built != null) {
            try {
                built.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** The classes the plan runs tests of. */
    private static List<Class<?>> classes(TestPlan plan) {
        List<Class<?>> classes = new ArrayList<>();
        Deque<TestIdentifier> left = new ArrayDeque<>(plan.getRoots());
        while (!left.isEmpty()) {
            TestIdentifier identifier = left.pop();
            identifier.getSource().ifPresent(source -> {
                if (source instanceof ClassSource it && !classes.contains(it.getJavaClass())) {
                    classes.add(it.getJavaClass());
                }
            });
            left.addAll(plan.getChildren(identifier));
        }
        return classes;
    }
}
