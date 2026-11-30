package souther.nativecode;

import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Builds every {@link Fixture} a static field of a class about to run declares, and everything
 * those are made of, before any test of the plan starts; a class that is not about to run has
 * nothing built for it. Then, as each class and test of this module runs, says on its thread what
 * is running, so that building inside a test is refused where the test did not say building is
 * its point ({@link Fixture#notInATest}).
 *
 * <p>A class of another module, which reaches these fixtures through this module's test jar, is
 * neither: its tests build what they ask of as they did, and declare nothing here.
 */
public final class FixturesBuilt implements TestExecutionListener {

    /** Where this module's test classes are, which is where this class is. */
    private static final java.nio.file.Path HERE = souther.bindings.Classes.of(FixturesBuilt.class);

    @Override
    public void testPlanExecutionStarted(TestPlan plan) {
        Set<Fixture<?>> declared = new LinkedHashSet<>();
        for (Class<?> type : classes(plan)) {
            if (!ofThisModule(type)) {
                continue;
            }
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
        }
        Fixture.Plan.running = declared.isEmpty() ? null
                : Fixture.Plan.built(declared, Runtime.getRuntime().availableProcessors());
    }

    @Override
    public void testPlanExecutionFinished(TestPlan plan) {
        Fixture.Plan.running = null;
    }

    @Override
    public void executionStarted(TestIdentifier identifier) {
        underway(identifier).ifPresent(it -> Fixture.UNDERWAY.get().push(it));
    }

    @Override
    public void executionFinished(TestIdentifier identifier, TestExecutionResult result) {
        if (underway(identifier).isPresent()) {
            Deque<Fixture.Underway> underway = Fixture.UNDERWAY.get();
            underway.pop();
            if (underway.isEmpty()) {
                Fixture.UNDERWAY.remove();
            }
        }
    }

    /** What runs for {@code identifier}, where it is a class or a test of this module. */
    private static java.util.Optional<Fixture.Underway> underway(TestIdentifier identifier) {
        TestSource source = identifier.getSource().orElse(null);
        return switch (source) {
            case ClassSource it when ofThisModule(it.getJavaClass()) -> java.util.Optional.of(
                    new Fixture.Underway(it.getJavaClass().getSimpleName(),
                            building(it.getJavaClass())));
            case MethodSource it when ofThisModule(it.getJavaClass()) -> java.util.Optional.of(
                    new Fixture.Underway(it.getJavaClass().getSimpleName() + "."
                            + it.getMethodName(), it.getJavaMethod()
                            .isAnnotationPresent(BuildsInTheTest.class)
                            || building(it.getJavaClass())));
            case null, default -> java.util.Optional.empty();
        };
    }

    /** Whether {@code type}, or a class it is nested in, says building is its tests' point. */
    private static boolean building(Class<?> type) {
        for (Class<?> at = type; at != null; at = at.getEnclosingClass()) {
            if (at.isAnnotationPresent(BuildsInTheTest.class)) {
                return true;
            }
        }
        return false;
    }

    private static boolean ofThisModule(Class<?> type) {
        return OF_THIS_MODULE.get(type);
    }

    /** Whether a class is of this module, worked out once for each class and not at each test. */
    private static final ClassValue<Boolean> OF_THIS_MODULE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return souther.bindings.Classes.of(type).equals(HERE);
        }
    };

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
