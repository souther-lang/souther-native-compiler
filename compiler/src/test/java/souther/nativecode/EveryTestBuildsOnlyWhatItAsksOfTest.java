package souther.nativecode;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import souther.bindings.Classes;

import java.lang.classfile.ClassModel;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No test of this module builds anything but what it says it asks about: what JUnit runs of it
 * reaches no build ({@link Reaching}), but through a fixture's making, which is run before the
 * tests, or where the test or its class says building is its point ({@link BuildsInTheTest}).
 *
 * <p>What {@link Reaching} does not follow, a call through an interface among it, is held as the
 * tests run where it leads to the tests' own helpers that build ({@link Fixture#building}); where
 * it leads straight to the compiler, the driver or the command, nothing holds it, and a test
 * written that way is this check's to be extended for.
 */
class EveryTestBuildsOnlyWhatItAsksOfTest {

    /** The classes this module's tests were compiled to, read before the tests. */
    private static final Fixture<Map<String, ClassModel>> TESTS =
            Fixture.of(() -> Reaching.classes(Classes.of(Reaching.class)));

    /**
     * What builds, by the class that has it and its name, or {@code *} for every method of a class
     * whose methods all build or ready what does, so that one added to it later is a build
     * already: a program checked, an object compiled, a library or an executable linked, the
     * driver fetched, and the command, which does all of them, run where it is run and not where a
     * command line is only read. The tests' own helpers are named method by method, since they
     * hold other methods too, and are held as they run as well ({@link Fixture#building}).
     */
    static final Map<String, Set<String>> BUILDS = Map.of(
            "souther/nativecode/Checked", Set.of("of"),
            "souther/compiler/program/CheckedProgram", Set.of("of"),
            "souther/compiler/Compiler", Set.of("*"),
            "souther/nativecode/NativeCompiler", Set.of("*"),
            "souther/nativecode/NativeArtifacts", Set.of("object", "built", "executable", "linked"),
            "souther/nativecode/Running", Set.of("built"),
            "souther/nativecode/Main", Set.of("run", "main"));

    private static final Reaching.Sought A_BUILD = (before, owner, name, descriptor) -> {
        Set<String> named = BUILDS.getOrDefault(owner, Set.of());
        return named.contains(name) || (named.contains("*") && !name.startsWith("<"));
    };

    @Test
    void noTestReachesABuildButThroughAFixtureOrBySayingSo() throws Exception {
        Map<String, ClassModel> classes = new java.util.TreeMap<>(TESTS.get());
        // The examples below build where a test runs, as they have to: they are what this asks.
        classes.keySet().removeIf(it -> it.startsWith(internal(getClass()) + "$"));

        assertThat(reached(classes)).as("tests reaching a build by a way other than a fixture,"
                + " and not marked @BuildsInTheTest, each with the way it is reached").isEmpty();
    }

    @Test
    void aBuildIsFoundHoweverItIsReached() throws Exception {
        Map<String, ClassModel> classes = new java.util.TreeMap<>(TESTS.get());
        classes.keySet().retainAll(List.of(internal(Examples.class),
                internal(Examples.Helped.class)));

        assertThat(reached(classes).keySet()).containsExactlyInAnyOrder(
                internal(Examples.class) + ".inTheTest",
                internal(Examples.class) + ".<init>",
                internal(Examples.class) + ".throughAMakingRunHere",
                internal(Examples.class) + ".throughAnyMethodOfTheCompiler",
                internal(Examples.class) + ".throughAHelper",
                internal(Examples.class) + ".onAThreadOfItsOwn",
                internal(Examples.class) + ".beforeAll",
                internal(Examples.class) + ".<clinit>",
                internal(Examples.Helped.class) + ".throughAnotherClass");
    }

    /**
     * What says building is a test's point says it of what builds and of nothing else: a class
     * says it only where every test it has builds, and a method only where it builds. Said of
     * more, it would let what is added there next build without anyone having said so.
     */
    @Test
    void whatSaysItBuildsSaysItOfWhatBuildsAlone() throws Exception {
        Map<String, ClassModel> classes = new java.util.TreeMap<>(TESTS.get());
        classes.keySet().removeIf(it -> it.startsWith(internal(getClass()) + "$"));
        java.util.Set<String> building =
                Reaching.reached(classes, A_BUILD, Deprecated.class, true).keySet();
        java.util.List<String> saidOfMore = new java.util.ArrayList<>();
        for (String name : classes.keySet()) {
            Class<?> type = Class.forName(name.replace('/', '.'), false,
                    getClass().getClassLoader());
            for (java.lang.reflect.Method method : type.getDeclaredMethods()) {
                boolean test = method.isAnnotationPresent(Test.class)
                        || method.isAnnotationPresent(ParameterizedTest.class);
                boolean said = method.isAnnotationPresent(BuildsInTheTest.class)
                        || (test && type.isAnnotationPresent(BuildsInTheTest.class));
                if (said && !building.contains(name + "." + method.getName())) {
                    saidOfMore.add(name + "." + method.getName());
                }
            }
        }
        assertThat(saidOfMore).as("tests said to build, by their method or their class, that do"
                + " not").isEmpty();
    }

    private static Map<String, String> reached(Map<String, ClassModel> classes) {
        return Reaching.reached(classes, A_BUILD, BuildsInTheTest.class, true);
    }

    private static String internal(Class<?> type) {
        return type.getName().replace('.', '/');
    }

    /**
     * A test reaching each kind of way, and one not reaching any, for the rule to be held to.
     * Never run: what is read of it is its bytecode.
     */
    @SuppressWarnings("unused")
    static final class Examples {

        static {
            Checked.of(List.of("module loaded"));
        }

        static final Fixture<Object> DECLARED = Fixture.of(() -> Checked.of(List.of("module m")));

        static final Fixture<Object> MAPPED = DECLARED.map(it -> Checked.of(List.of("module n")));

        /** Run by JUnit's constructing the class for every test, which is a build each time. */
        private final Object initialized = Checked.of(List.of("module m"));

        @BeforeAll
        static void beforeAll() {
            Checked.of(List.of("module m"));
        }

        @Test
        void inTheTest() {
            Checked.of(List.of("module m"));
        }

        @Test
        void throughAHelper() {
            helper();
        }

        @Test
        void onAThreadOfItsOwn() throws InterruptedException {
            Thread thread = new Thread(() -> Checked.of(List.of("module m")));
            thread.start();
            thread.join();
        }

        @Test
        void throughAFixture() throws Exception {
            DECLARED.get();
            MAPPED.get();
        }

        @Test
        void throughAMakingRunHere() throws Exception {
            Fixture.Making<Object> making = () -> Checked.of(List.of("module m"));
            making.make();
        }

        @Test
        void throughAnyMethodOfTheCompiler() {
            souther.compiler.Compiler.compileWithWarnings("module m");
        }

        @Test
        @BuildsInTheTest("an example of one that says so")
        void sayingSo() {
            Checked.of(List.of("module m"));
        }

        private static void helper() {
            Checked.of(List.of("module m"));
        }

        static final class Helped {

            @Test
            void throughAnotherClass() {
                Examples.helper();
            }
        }
    }
}
