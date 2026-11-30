package souther.nativecode;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import souther.bindings.Classes;

import java.io.IOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.DirectMethodHandleDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No test of this module builds anything but what it says it asks about. Every way a test can
 * reach a build is followed through the classes the tests were compiled to: a call of a helper, of
 * a helper's helper, of a lambda or a method reference wherever it is run, on whatever thread. A
 * lambda made as a {@link Fixture}'s making function is where that stops, since it is run before
 * the tests and not by them. A test, or a class, that says building is its point
 * ({@link BuildsInTheTest}) is not followed.
 *
 * <p>Followed from where JUnit starts what a class runs: each test and each method run before or
 * after one, and each class's static initializer, which runs as {@link FixturesBuilt} reads the
 * fixtures declared and would build one at a time, with nothing beside it.
 *
 * <p>Read off the bytecode and not the sources, so a call written any way at all is a call: a
 * rule over the text would have to know every spelling a call can have, and a guard at run time
 * would have to sit on every path that builds and every thread a test starts.
 */
class EveryTestBuildsOnlyWhatItAsksOfTest {

    /**
     * What builds, by the class that has it and its name: a program checked, an object compiled,
     * a library or an executable linked, and the command, which does all of them.
     */
    static final Map<String, Set<String>> BUILDS = Map.of(
            "souther/nativecode/Checked", Set.of("of"),
            "souther/compiler/program/CheckedProgram", Set.of("of"),
            "souther/compiler/Compiler", Set.of("compile"),
            "souther/nativecode/NativeCompiler", Set.of("compile", "library", "driven"),
            "souther/nativecode/NativeArtifacts", Set.of("object", "built", "executable", "linked"),
            "souther/nativecode/Running", Set.of("built"),
            "souther/nativecode/Main", Set.of("run"));

    /** What JUnit runs of a class: its tests, and what it runs before and after them. */
    private static final Set<String> STARTED = Set.of(
            "Lorg/junit/jupiter/api/Test;", "Lorg/junit/jupiter/params/ParameterizedTest;",
            "Lorg/junit/jupiter/api/RepeatedTest;", "Lorg/junit/jupiter/api/TestFactory;",
            "Lorg/junit/jupiter/api/TestTemplate;", "Lorg/junit/jupiter/api/BeforeAll;",
            "Lorg/junit/jupiter/api/BeforeEach;", "Lorg/junit/jupiter/api/AfterEach;",
            "Lorg/junit/jupiter/api/AfterAll;");

    /** The interfaces a fixture's making function is made as, which a test never runs. */
    private static final Set<String> MAKING = Set.of(
            "Lsouther/nativecode/Fixture$Making;", "Lsouther/nativecode/Fixture$Mapping;",
            "Lsouther/nativecode/Fixture$Combining;");

    private static final String SAYS_SO = "Lsouther/nativecode/BuildsInTheTest;";

    @Test
    void noTestReachesABuildButThroughAFixtureOrBySayingSo() throws IOException {
        Map<String, ClassModel> classes = classes(Classes.of(getClass()));
        // The examples below build where a test runs, as they have to: they are what this asks.
        classes.keySet().removeIf(it -> it.startsWith(Type.internal(getClass()) + "$"));

        assertThat(reached(classes)).as("tests reaching a build by a way other than a fixture,"
                + " and not marked @BuildsInTheTest, each with the way it is reached").isEmpty();
    }

    @Test
    void aBuildIsFoundHoweverItIsReached() throws IOException {
        Map<String, ClassModel> classes = classes(Classes.of(getClass()));
        classes.keySet().retainAll(List.of(Type.internal(Examples.class),
                Type.internal(Examples.Helped.class)));

        assertThat(reached(classes).keySet()).containsExactlyInAnyOrder(
                Type.internal(Examples.class) + ".inTheTest",
                Type.internal(Examples.class) + ".throughAHelper",
                Type.internal(Examples.class) + ".onAThreadOfItsOwn",
                Type.internal(Examples.class) + ".beforeAll",
                Type.internal(Examples.class) + ".<clinit>",
                Type.internal(Examples.Helped.class) + ".throughAnotherClass");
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

    /**
     * Each method JUnit starts that reaches a build, by its class and name, with the way it reaches
     * it.
     */
    static Map<String, String> reached(Map<String, ClassModel> classes) {
        Map<String, MethodModel> methods = new HashMap<>();
        Map<String, String> classOf = new HashMap<>();
        for (ClassModel type : classes.values()) {
            for (MethodModel method : type.methods()) {
                String key = key(type.thisClass().asInternalName(), method);
                methods.put(key, method);
                classOf.put(key, type.thisClass().asInternalName());
            }
        }
        Map<String, String> reached = new LinkedHashMap<>();
        for (ClassModel type : classes.values()) {
            String owner = type.thisClass().asInternalName();
            if (saysSo(type, classes)) {
                continue;
            }
            for (MethodModel method : type.methods()) {
                boolean started = method.methodName().equalsString("<clinit>")
                        || annotations(method).stream().anyMatch(STARTED::contains);
                if (!started || annotations(method).contains(SAYS_SO)) {
                    continue;
                }
                String way = way(key(owner, method), methods, classes);
                if (way != null) {
                    reached.put(owner + "." + method.methodName().stringValue(), way);
                }
            }
        }
        return reached;
    }

    /**
     * The way {@code from} reaches a build, as the calls it makes there, or null where it reaches
     * none.
     */
    private static String way(String from, Map<String, MethodModel> methods,
                              Map<String, ClassModel> classes) {
        Map<String, String> cameFrom = new HashMap<>();
        Deque<String> left = new ArrayDeque<>(List.of(from));
        cameFrom.put(from, null);
        while (!left.isEmpty()) {
            String at = left.pop();
            MethodModel method = methods.get(at);
            if (method == null || method.code().isEmpty()) {
                continue;
            }
            for (var element : method.code().orElseThrow()) {
                String next = switch (element) {
                    case InvokeInstruction call -> called(call.owner().asInternalName(),
                            call.name().stringValue(), call.type().stringValue(), classes);
                    case InvokeDynamicInstruction made -> madeOf(made);
                    default -> null;
                };
                if (next == null || cameFrom.containsKey(next)) {
                    continue;
                }
                cameFrom.put(next, at);
                if (builds(next)) {
                    List<String> path = new ArrayList<>();
                    for (String step = next; step != null; step = cameFrom.get(step)) {
                        path.addFirst(step.substring(0, step.indexOf('(')));
                    }
                    return String.join(" -> ", path);
                }
                left.push(next);
            }
        }
        return null;
    }

    /**
     * The method a call reaches, where it is a build or of a class the tests were compiled to,
     * found up that class's superclasses; and null where it is neither.
     */
    private static String called(String owner, String name, String descriptor,
                                 Map<String, ClassModel> classes) {
        if (BUILDS.getOrDefault(owner, Set.of()).contains(name)) {
            return owner + "." + name + descriptor;
        }
        for (String at = owner; at != null && classes.containsKey(at); ) {
            ClassModel type = classes.get(at);
            for (MethodModel method : type.methods()) {
                if (method.methodName().equalsString(name)
                        && method.methodType().equalsString(descriptor)) {
                    return key(at, method);
                }
            }
            at = type.superclass().map(it -> it.asInternalName()).orElse(null);
        }
        return null;
    }

    /**
     * What a lambda or a method reference runs, where it is made as anything but a fixture's
     * making function: it is run wherever it is handed, a thread among them.
     */
    private static String madeOf(InvokeDynamicInstruction made) {
        if (MAKING.contains(made.typeSymbol().returnType().descriptorString())) {
            return null;
        }
        for (var argument : made.bootstrapArgs()) {
            if (argument instanceof DirectMethodHandleDesc handle) {
                String owner = handle.owner().descriptorString();
                return owner.substring(1, owner.length() - 1) + "." + handle.methodName()
                        + handle.lookupDescriptor();
            }
        }
        return null;
    }

    private static boolean builds(String method) {
        String owner = method.substring(0, method.lastIndexOf('.', method.indexOf('(')));
        String name = method.substring(owner.length() + 1, method.indexOf('('));
        return BUILDS.getOrDefault(owner, Set.of()).contains(name);
    }

    /** Whether {@code type}, or a class it is nested in, says building is its tests' point. */
    private static boolean saysSo(ClassModel type, Map<String, ClassModel> classes) {
        String name = type.thisClass().asInternalName();
        for (String at = name; ; at = at.substring(0, at.lastIndexOf('$'))) {
            ClassModel model = classes.get(at);
            if (model != null && annotations(model).contains(SAYS_SO)) {
                return true;
            }
            if (!at.contains("$")) {
                return false;
            }
        }
    }

    private static List<String> annotations(MethodModel method) {
        return method.findAttribute(Attributes.runtimeVisibleAnnotations())
                .map(it -> it.annotations().stream()
                        .map(annotation -> annotation.className().stringValue()).toList())
                .orElse(List.of());
    }

    private static List<String> annotations(ClassModel type) {
        return type.findAttribute(Attributes.runtimeVisibleAnnotations())
                .map(it -> it.annotations().stream()
                        .map(annotation -> annotation.className().stringValue()).toList())
                .orElse(List.of());
    }

    private static String key(String owner, MethodModel method) {
        return owner + "." + method.methodName().stringValue() + method.methodType().stringValue();
    }

    /** Every class under {@code root}, by its internal name. */
    static Map<String, ClassModel> classes(Path root) throws IOException {
        Map<String, ClassModel> classes = new java.util.TreeMap<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(it -> it.toString().endsWith(".class")).toList()) {
                ClassModel model = ClassFile.of().parse(Files.readAllBytes(file));
                classes.put(model.thisClass().asInternalName(), model);
            }
        }
        return classes;
    }

    private static final class Type {
        static String internal(Class<?> type) {
            return type.getName().replace('.', '/');
        }
    }
}
