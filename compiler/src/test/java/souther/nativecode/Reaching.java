package souther.nativecode;

import java.io.IOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.Instruction;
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
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * What the tests reach as JUnit runs them, as their bytecode names it: the one reading the rules
 * about what a test may do while it runs are held to, so that each says only what it looks for
 * and what excuses a test from it.
 *
 * <p>Followed from what JUnit runs of a class: each test, each method run before or after one, and
 * the constructor and the static initializer of a class with any of those, which JUnit calls for
 * every test, and which {@link FixturesBuilt} runs as it reads the fixtures declared. A class
 * called into from there has its static initializer followed as well. Followed through every
 * static, special and virtual call to the method the call names, or the one a superclass among the
 * classes read declares, and through every lambda and method reference to what it runs, wherever
 * and on whatever thread it is run,
 * but for a fixture's making handed straight to {@link Fixture#of}, {@link Fixture#map},
 * {@link Fixture#combine} or {@link Fixture#all} where a rule says that is run before the tests.
 *
 * <p>Not followed: a call through an interface, a virtual call an override chosen as the program
 * runs answers, and anything reflection reaches. A rule that has to see those says how.
 */
public final class Reaching {

    /**
     * What a rule looks for: a call of {@code name} of {@code descriptor} on {@code owner}, after
     * {@code before}, null where the call is first.
     */
    @FunctionalInterface
    public interface Sought {
        boolean is(Instruction before, String owner, String name, String descriptor);
    }

    /** The factories a fixture's making is handed to, which run it before the tests. */
    private static final Set<String> FACTORIES = Set.of("of", "map", "combine", "all");

    /** The interfaces a fixture's making is made as. */
    private static final Set<String> MAKING = Set.of(
            "Lsouther/nativecode/Fixture$Making;", "Lsouther/nativecode/Fixture$Mapping;",
            "Lsouther/nativecode/Fixture$Combining;");

    /** What JUnit runs of a class: its tests, and what it runs before and after them. */
    private static final Set<String> STARTED = Set.of(
            "Lorg/junit/jupiter/api/Test;", "Lorg/junit/jupiter/params/ParameterizedTest;",
            "Lorg/junit/jupiter/api/RepeatedTest;", "Lorg/junit/jupiter/api/TestFactory;",
            "Lorg/junit/jupiter/api/TestTemplate;", "Lorg/junit/jupiter/api/BeforeAll;",
            "Lorg/junit/jupiter/api/BeforeEach;", "Lorg/junit/jupiter/api/AfterEach;",
            "Lorg/junit/jupiter/api/AfterAll;");

    private Reaching() {}


    /**
     * Every class under {@code root}, by its internal name. What is read is read further as it is
     * asked, and not by two threads at once: each rule reads its own, in a fixture of its class,
     * whose tests run one after another.
     */
    public static Map<String, ClassModel> classes(Path root) throws IOException {
        Map<String, ClassModel> classes = new TreeMap<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(it -> it.toString().endsWith(".class")).toList()) {
                ClassModel model = ClassFile.of().parse(Files.readAllBytes(file));
                classes.put(model.thisClass().asInternalName(), model);
            }
        }
        return classes;
    }

    /**
     * Each method JUnit starts among {@code classes} that reaches what is {@code sought}, by its
     * class and name, with the calls it reaches it by; but for one that is, or whose class or a
     * class it is nested in is, annotated {@code excused}. Where {@code makingsRunBefore}, a
     * fixture's making handed to a factory is not followed.
     */
    public static Map<String, String> reached(Map<String, ClassModel> classes, Sought sought,
                                              Class<?> excused, boolean makingsRunBefore) {
        String excuse = "L" + excused.getName().replace('.', '/') + ";";
        Map<String, MethodModel> methods = new HashMap<>();
        for (ClassModel type : classes.values()) {
            for (MethodModel method : type.methods()) {
                methods.put(key(type.thisClass().asInternalName(), method), method);
            }
        }
        Map<String, String> reached = new LinkedHashMap<>();
        // Every method a search found nothing from reaches nothing, and is not searched again.
        Set<String> nothing = new java.util.HashSet<>();
        for (ClassModel type : classes.values()) {
            if (excusedAt(type, classes, excuse)) {
                continue;
            }
            String owner = type.thisClass().asInternalName();
            boolean tested = type.methods().stream()
                    .anyMatch(it -> annotations(it).stream().anyMatch(STARTED::contains));
            for (MethodModel method : type.methods()) {
                boolean started = (tested && (method.methodName().equalsString("<clinit>")
                        || method.methodName().equalsString("<init>")))
                        || annotations(method).stream().anyMatch(STARTED::contains);
                if (!started || annotations(method).contains(excuse)) {
                    continue;
                }
                String way = way(key(owner, method), methods, classes, sought, makingsRunBefore,
                        nothing);
                if (way != null) {
                    reached.put(owner + "." + method.methodName().stringValue(), way);
                }
            }
        }
        return reached;
    }

    /**
     * Each method among {@code classes} that itself calls what is {@code sought}, by its class and
     * name, with what it calls: for a rule about what code does in itself, and not as a test.
     */
    public static Map<String, String> called(Map<String, ClassModel> classes, Sought sought) {
        Map<String, String> calling = new TreeMap<>();
        for (ClassModel type : classes.values()) {
            for (MethodModel method : type.methods()) {
                List<Instruction> code = code(method);
                for (int at = 0; at < code.size(); at++) {
                    if (code.get(at) instanceof InvokeInstruction call && sought.is(
                            at == 0 ? null : code.get(at - 1), call.owner().asInternalName(),
                            call.name().stringValue(), call.type().stringValue())) {
                        calling.put(type.thisClass().asInternalName() + "."
                                        + method.methodName().stringValue(),
                                call.owner().asInternalName() + "." + call.name().stringValue());
                    }
                }
            }
        }
        return calling;
    }

    private static String way(String from, Map<String, MethodModel> methods,
                              Map<String, ClassModel> classes, Sought sought,
                              boolean makingsRunBefore, Set<String> nothing) {
        Map<String, String> cameFrom = new HashMap<>();
        cameFrom.put(from, null);
        Deque<String> left = new ArrayDeque<>(List.of(from));
        while (!left.isEmpty()) {
            String at = left.pop();
            MethodModel method = methods.get(at);
            if (method == null) {
                continue;
            }
            List<Instruction> code = code(method);
            for (int index = 0; index < code.size(); index++) {
                Instruction before = index == 0 ? null : code.get(index - 1);
                String[] target = switch (code.get(index)) {
                    case InvokeInstruction call -> new String[] {call.owner().asInternalName(),
                            call.name().stringValue(), call.type().stringValue()};
                    case InvokeDynamicInstruction made -> makingsRunBefore
                            && handedToAFactory(made, index + 1 < code.size()
                            ? code.get(index + 1) : null) ? null : runs(made);
                    default -> null;
                };
                if (target == null) {
                    continue;
                }
                if (sought.is(before, target[0], target[1], target[2])) {
                    List<String> path = new ArrayList<>();
                    path.add(target[0] + "." + target[1]);
                    for (String step = at; step != null; step = cameFrom.get(step)) {
                        path.addFirst(step.substring(0, step.indexOf('(')));
                    }
                    return String.join(" -> ", path);
                }
                // A class called into is initialized first, which runs its static initializer.
                for (String next : new String[] {declared(target[0], target[1], target[2], classes),
                        declared(target[0], "<clinit>", "()V", classes)}) {
                    if (next != null && !cameFrom.containsKey(next) && !nothing.contains(next)) {
                        cameFrom.put(next, at);
                        left.push(next);
                    }
                }
            }
        }
        nothing.addAll(cameFrom.keySet());
        return null;
    }

    /** Whether a lambda made as a fixture's making is handed, by {@code then}, to a factory. */
    private static boolean handedToAFactory(InvokeDynamicInstruction made, Instruction then) {
        return MAKING.contains(made.typeSymbol().returnType().descriptorString())
                && then instanceof InvokeInstruction handed
                && handed.owner().asInternalName().equals("souther/nativecode/Fixture")
                && FACTORIES.contains(handed.name().stringValue());
    }

    /** What a lambda or a method reference runs: its owner, name and descriptor. */
    private static String[] runs(InvokeDynamicInstruction made) {
        for (var argument : made.bootstrapArgs()) {
            if (argument instanceof DirectMethodHandleDesc handle) {
                String owner = handle.owner().descriptorString();
                return new String[] {owner.substring(1, owner.length() - 1), handle.methodName(),
                        handle.lookupDescriptor()};
            }
        }
        return null;
    }

    /** The method a call reaches among {@code classes}, found up the superclasses, or null. */
    private static String declared(String owner, String name, String descriptor,
                                   Map<String, ClassModel> classes) {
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

    private static List<Instruction> code(MethodModel method) {
        return method.code().map(it -> it.elementStream()
                .filter(element -> element instanceof Instruction)
                .map(element -> (Instruction) element).toList()).orElse(List.of());
    }

    private static boolean excusedAt(ClassModel type, Map<String, ClassModel> classes,
                                     String excuse) {
        for (String at = type.thisClass().asInternalName(); ;
             at = at.substring(0, at.lastIndexOf('$'))) {
            ClassModel model = classes.get(at);
            if (model != null && annotations(model).contains(excuse)) {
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
}
