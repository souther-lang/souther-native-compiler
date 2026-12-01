package souther.bindings.testkit;

import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Builds the hosts of every class about to run before any of them runs ({@link HostSuite}): each
 * {@link HostSuite.Scenario} a static field of one of those classes holds, every suite's as one
 * program. A class that is not about to run has nothing built for it.
 *
 * <p>A host is named for its class and its field, in lower case, as a package and a module are
 * named: a name is unique where the classes of a package and the fields of a class are.
 *
 * <p>What a plan built is its own, and let go of when it finishes ({@link HostSuite}).
 */
public final class HostsBuilt implements TestExecutionListener {

    private final Set<TestPlan> started = java.util.concurrent.ConcurrentHashMap.newKeySet();

    @Override
    public void testPlanExecutionStarted(TestPlan plan) {
        Map<HostSuite, Map<HostSuite.Scenario, String>> suites = new LinkedHashMap<>();
        for (Class<?> type : classes(plan)) {
            try {
                declaredBy(type, suites);
            } catch (VirtualMachineError failed) {
                throw failed;
            } catch (Throwable failed) {
                // A class whose static initializer fails, whatever it throws, has no host built,
                // and is told why when JUnit loads it to run its tests; the others are built.
            }
        }
        HostSuite.started(suites);
        started.add(plan);
    }

    /** The scenarios {@code type}'s static fields hold, put among {@code suites}' by name. */
    private static void declaredBy(Class<?> type,
                                   Map<HostSuite, Map<HostSuite.Scenario, String>> suites) {
        for (Field field : type.getDeclaredFields()) {
            if (field.getType() != HostSuite.Scenario.class
                    || !Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            HostSuite.Scenario scenario;
            try {
                scenario = (HostSuite.Scenario) field.get(null);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
            String name = (type.getSimpleName().replaceFirst("Test$", "") + "_"
                    + field.getName()).toLowerCase(Locale.ROOT);
            suites.computeIfAbsent(scenario.suite(), it -> new LinkedHashMap<>())
                    .put(scenario, name);
        }
    }

    @Override
    public void testPlanExecutionFinished(TestPlan plan) {
        if (started.remove(plan)) {
            HostSuite.ended();
        }
    }

    /** The classes the plan runs tests of. */
    private static Set<Class<?>> classes(TestPlan plan) {
        Set<Class<?>> classes = new LinkedHashSet<>();
        Deque<TestIdentifier> left = new ArrayDeque<>(plan.getRoots());
        while (!left.isEmpty()) {
            TestIdentifier identifier = left.pop();
            identifier.getSource().ifPresent(source -> {
                if (source instanceof ClassSource it) {
                    classes.add(it.getJavaClass());
                }
            });
            left.addAll(plan.getChildren(identifier));
        }
        return classes;
    }
}
