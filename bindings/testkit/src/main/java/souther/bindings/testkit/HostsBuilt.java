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
 * <p>What a plan built is its own, and let go of when it finishes: a scenario a later plan does not
 * declare is refused there, rather than run on what an earlier one built. One plan uses a suite at
 * a time, since a suite builds into one directory: a plan started while another still uses one of
 * its suites has each of that suite's scenarios refused, and builds nothing there.
 */
public final class HostsBuilt implements TestExecutionListener {

    /** The suites a plan running uses, which no other plan may until it finishes. */
    private static final java.util.Set<HostSuite> IN_USE =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    private final Map<TestPlan, Map<HostSuite, Map<HostSuite.Scenario, String>>> built =
            new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    public void testPlanExecutionStarted(TestPlan plan) {
        Map<HostSuite, Map<HostSuite.Scenario, String>> suites = new LinkedHashMap<>();
        for (Class<?> type : classes(plan)) {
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
        Map<HostSuite, Map<HostSuite.Scenario, String>> held = new LinkedHashMap<>();
        suites.forEach((suite, scenarios) -> {
            if (IN_USE.add(suite)) {
                held.put(suite, scenarios);
                suite.build(scenarios);
            } else {
                suite.refuse(scenarios, "this suite is in use by another plan running in this"
                        + " JVM, and builds into one directory for one plan at a time");
            }
        });
        built.put(plan, held);
    }

    @Override
    public void testPlanExecutionFinished(TestPlan plan) {
        Map<HostSuite, Map<HostSuite.Scenario, String>> suites = built.remove(plan);
        if (suites != null) {
            suites.forEach((suite, scenarios) -> {
                suite.forget(scenarios.keySet());
                IN_USE.remove(suite);
            });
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
