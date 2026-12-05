package souther.bindings.php;

import org.jspecify.annotations.Nullable;
import souther.bindings.BindingInput;
import souther.bindings.Manifest;
import souther.bindings.Manifest.Case;
import souther.bindings.Manifest.Declaration;
import souther.bindings.Manifest.Function;
import souther.bindings.Manifest.Shape;
import souther.bindings.Manifest.Type;
import souther.bindings.Manifest.Word;
import souther.bindings.NotBindable;
import souther.bindings.SurfaceFingerprint;
import souther.bindings.ValueCrossing;
import souther.bindings.php.Crossing.Given;
import souther.bindings.php.Crossing.GivenFunction;
import souther.bindings.php.Crossing.GivenList;
import souther.bindings.php.Crossing.GivenOptional;
import souther.bindings.php.Crossing.GivenTuple;
import souther.bindings.php.Crossing.Member;
import souther.bindings.php.Crossing.OneOf;
import souther.bindings.php.Crossing.Received;
import souther.bindings.php.Crossing.ReceivedFunction;
import souther.bindings.php.Crossing.ReceivedList;
import souther.bindings.php.Crossing.ReceivedOptional;
import souther.bindings.php.Crossing.ReceivedTuple;
import souther.bindings.php.Crossing.Told;
import souther.bindings.php.Crossing.Whole;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Writes the PHP a host calls a library through, from the manifest the build wrote beside it.
 *
 * <p>Reads the manifest and nothing else: not the checked program, and nothing of how a value is
 * laid out. What it writes is the manifest's surface as PHP types — a class for each published
 * type, an interface for each sum, a static function for each behavior, and a class for each
 * behavior as an application holds one, bound to what it requires or extended to implement it —
 * over the runtime package in {@code bindings/php/runtime}, which is where a run's arena, a value's
 * lifetime and what each status means are kept. The FFI declarations are the ones the build wrote,
 * copied beside it.
 *
 * <p>What a host has no way to reach is not written: a behavior the manifest says is unavailable, a
 * field with no {@code read}, a type PHP has no representation for. A function that could not be
 * called would be one a caller finds out about by calling it. How a value crosses is read off the
 * manifest's shape for it, and what is decided here is only how PHP holds it ({@link Crossing}).
 */
public final class PhpBindings {

    /** Where the declarations are copied to, beside the binding that loads them. */
    static final String DECLARATIONS = "souther.ffi.h";


    /** What says a directory is a PHP binding this wrote, and may be replaced whole. */

    private static final String RUNTIME = "\\Souther\\Runtime\\";

    /**
     * The version of what generated code calls of the runtime package that this writes against:
     * {@code Binding::PROTOCOL} in {@code bindings/php/runtime}, which a test holds to this.
     */
    static final int RUNTIME_PROTOCOL = 16;

    private final Manifest manifest;
    private final SurfaceFingerprint surface;
    private final String root;
    private final Path into;

    /** What each declared type is, by {@code module.Name}. */
    private final Map<String, Declared> declared = new LinkedHashMap<>();

    /**
     * Each module, by its name: what a value crosses in a function of one module's is asked of that
     * module, whose own functions a list is built and read through. The library defines them under
     * the module, so a class of one module calling another's would reach across what one object
     * offers.
     */
    private final Map<String, Manifest.Module> modules = new LinkedHashMap<>();

    /** The class each behavior is written as, by {@code module.name}, where it has one. */
    private final Map<String, BehaviorClass> behaviorClasses = new LinkedHashMap<>();

    /** What a host constructs each behavior out of, by {@code module.name}. */
    private final Map<String, Manifest.Construction> constructions = new LinkedHashMap<>();

    /**
     * Each function value PHP hands the library, as PHP holds one, by the slot the binding keeps
     * for it, in the order they were first written: what the library calls a closure of PHP's
     * through. One for each function type as PHP holds it and not for each shape, since what a
     * closure is handed is made into the classes its type names, and two types crossing in one
     * shape are two sets of classes.
     */
    private final Map<List<Object>, GivenFunction> hosting = new LinkedHashMap<>();

    private PhpBindings(Manifest manifest, SurfaceFingerprint surface, String root, Path into) {
        this.manifest = manifest;
        this.surface = surface;
        this.root = root;
        this.into = into;
        for (Manifest.Module module : manifest.modules()) {
            for (Manifest.Construction construction : module.constructions()) {
                constructions.put(module.name() + "." + construction.name(), construction);
            }
        }
    }

    /** What constructing {@code key} requires injected, in order, and nothing where it requires nothing. */
    private List<Manifest.Required> requiresOf(String key) {
        Manifest.Construction construction = constructions.get(key);
        return construction == null ? List.of() : construction.requires();
    }

    /** What a host makes a capability of {@code key} through, as PHP writes the name, or {@code null}. */
    private String bindOf(String key) {
        Manifest.Construction construction = constructions.get(key);
        return construction == null || construction.bind() == null ? "null"
                : "'" + quotedInSingle(construction.bind().name()) + "'";
    }

    /**
     * Refuses what a generation under {@code namespace} would refuse whatever the manifest said: a
     * namespace PHP will not take. For a caller that builds the library in the same step, so that a
     * binding it was never going to write is refused before the library is.
     *
     * @throws NotBindable where the namespace would be refused
     */
    public static void refuseAhead(String namespace) {
        PhpNames.rootNamespace(namespace);
    }

    /**
     * Writes the binding of what the input's manifest describes into {@code into}, under the namespace
     * {@code namespace}, beside a copy of its declarations, the C declarations the build wrote
     * for an FFI to read, which the binding loads the library through; and answers {@code into}.
     *
     * <p>The namespace is the binding's own, and not read off the model, so that two libraries
     * publishing a module of the same name can stand in one application.
     *
     * @throws NotBindable where a name in the model is not one PHP takes
     */
    public static Path generate(BindingInput input, Path into, String namespace)
            throws IOException {
        String root = PhpNames.rootNamespace(namespace);
        Files.createDirectories(into);
        new PhpBindings(input.manifest(), input.fingerprint(), root, into).write();
        Path declarations = into.resolve(DECLARATIONS);
        input.declarations().copyTo(declarations);
        Files.writeString(declarations, surfaceDeclared(input.fingerprint()),
                StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        return into;
    }

    /**
     * The surface the declarations are of, as sixteen constants of four digits each, appended to the
     * copy the binding carries: an FFI scope says the constants it was declared with and nothing
     * else of them, so a request reading them under {@code ffi.enable=preload} learns whose
     * declarations the scope holds, and a binding refuses another binding's. Appended to the copy
     * and not written by the driver, since the surface is a digest of what the driver wrote.
     */
    static String surfaceDeclared(SurfaceFingerprint surface) {
        StringBuilder written = new StringBuilder("\n/* The surface these declarations are of, four"
                + " digits at a time: what a binding generated\n * with them says it was generated"
                + " from. */\nenum {\n");
        String hex = surface.hex();
        for (int at = 0; at < hex.length() / 4; at++) {
            written.append("    SOUTHER_SURFACE_").append(at).append(" = 0x")
                    .append(hex, at * 4, at * 4 + 4)
                    .append(at + 1 < hex.length() / 4 ? ",\n" : "\n");
        }
        return written.append("};\n").toString();
    }

    /** A declared type, and what PHP calls what is generated for it. */
    private record Declared(String module, Declaration declaration, String namespace, String name) {

        String fqcn() {
            return "\\" + namespace + "\\" + name;
        }

        String codec() {
            return fqcn() + "Codec";
        }

        String opaque() {
            return fqcn() + "Value";
        }

        String key() {
            return module + "." + declaration.name();
        }
    }

    /**
     * The class a behavior is written as: abstract where a host implements the behavior, and
     * otherwise final, bound to what the behavior requires.
     */
    private record BehaviorClass(String module, String name, String namespace, String className,
                                 boolean injected) {

        String fqcn() {
            return "\\" + namespace + "\\" + className;
        }

        String key() {
            return module + "." + name;
        }
    }

    private void write() throws IOException {
        PhpNames.Claimed namespaces = PhpNames.Claimed.classes("namespace " + root);
        for (Manifest.Module module : manifest.modules()) {
            String namespace = PhpNames.moduleNamespace(root, module.name());
            namespaces.claim(namespace.substring(root.length() + 1), "module `" + module.name() + "`");
            for (Declaration declaration : module.declarations()) {
                Declared it = new Declared(module.name(), declaration, namespace,
                        PhpNames.typeName(declaration.name(),
                                "type `" + module.name() + "." + declaration.name() + "`"));
                declared.put(it.key(), it);
            }
            modules.put(module.name(), module);
        }
        classes();
        for (Manifest.Module module : manifest.modules()) {
            module(module);
        }
        binding();
        autoload();
    }

    /**
     * Which behaviors are written as a class, of every module: each a host implements and can be
     * handed across to, and each published behavior a host can call whose every requirement has a
     * class too, since binding it hands an instance of each over.
     *
     * <p>A class is what this generator adds beside what the model publishes, and its name is this
     * generator's: the behavior's, made capital. So a name PHP will not take for it, or one that is
     * one class with another the module's binding writes, leaves the behavior with no class rather
     * than refusing the binding. The behavior is still a function on {@code Behaviors}, and what
     * requires it has no class either: a host implements a behavior through {@code Injections} and
     * calls one through {@code Behaviors} with no class at all. What the model itself names is
     * refused where PHP will not take it, as before.
     *
     * <p>The rows a behavior a host implements is held to are read through its class and nowhere
     * else. So the class of such a behavior with rows stands as a type's does: a class that only
     * adds to what a host can do gives way to it, and where its name is one PHP will not take, or
     * another that stands has it, the binding is refused, saying the name and what else has it,
     * rather than written with the rows out of a host's reach.
     *
     * @throws NotBindable where the class of a behavior with rows cannot be named
     */
    private void classes() {
        Map<String, BehaviorClass> candidates = new LinkedHashMap<>();
        Map<String, List<Manifest.Required>> requires = new LinkedHashMap<>();
        Set<String> heldToRows = new HashSet<>();
        for (Manifest.Module module : manifest.modules()) {
            String namespace = PhpNames.moduleNamespace(root, module.name());
            for (Manifest.Injection injection : module.injections()) {
                if (adapter(module, injection) != null) {
                    BehaviorClass it = new BehaviorClass(module.name(), injection.name(), namespace,
                            PhpNames.capitalized(injection.name()), true);
                    candidates.put(it.key(), it);
                    requires.put(it.key(), List.of());
                    if (!injection.examples().isEmpty()) {
                        heldToRows.add(it.key());
                    }
                }
            }
            Crossings crossings = in(module.name());
            for (Manifest.Behavior behavior : module.behaviors()) {
                String key = module.name() + "." + behavior.name();
                Manifest.Call call = behavior.call().available();
                if (call != null
                        && crossings.givens(call.crossings().takes())
                        != null
                        && crossings.received(behavior.answers(), call.crossings().answers(), key)
                        != null) {
                    candidates.put(key, new BehaviorClass(module.name(), behavior.name(), namespace,
                            PhpNames.capitalized(behavior.name()), false));
                    requires.put(key, requiresOf(key));
                }
            }
        }

        // What requires a behavior with no class has none, so its name is not one to give way to.
        onlyWhatHasWhatItRequires(candidates, requires);

        // One class to PHP or to a file system is one file, whichever two claim it.
        Map<String, List<Claim>> claims = new LinkedHashMap<>();
        for (Manifest.Module module : manifest.modules()) {
            for (Map.Entry<String, String> core : coreClasses(module)) {
                claims.computeIfAbsent(module.name() + "\n" + PhpNames.asAFile(core.getKey()),
                        key -> new ArrayList<>()).add(new Claim(core.getValue(), null, true));
            }
        }
        Set<String> withoutAClass = new HashSet<>();
        for (BehaviorClass it : candidates.values()) {
            String what = "the class of behavior `" + it.key() + "`";
            boolean stands = heldToRows.contains(it.key());
            if (PhpNames.takesAsClass(it.className())) {
                claims.computeIfAbsent(it.module() + "\n" + PhpNames.asAFile(it.className()),
                        key -> new ArrayList<>())
                        .add(new Claim(what + ", `" + it.className() + "`", it, stands));
            } else if (stands) {
                throw new NotBindable(what + " would be `" + it.className()
                        + "`, which PHP takes for no class's name" + readThroughItsClass(it));
            } else {
                withoutAClass.add(it.key());
            }
        }
        for (List<Claim> ofOneName : claims.values()) {
            if (ofOneName.size() == 1) {
                continue;
            }
            List<Claim> standing = ofOneName.stream().filter(Claim::stands).toList();
            for (Claim it : standing) {
                if (it.behavior() != null && standing.size() > 1) {
                    Claim other = standing.get(standing.getFirst() == it ? 1 : 0);
                    throw new NotBindable(it.what() + ", and " + other.what()
                            + " are one class in namespace " + it.behavior().namespace()
                            + readThroughItsClass(it.behavior()));
                }
            }
            for (Claim it : ofOneName) {
                if (!it.stands()) {
                    withoutAClass.add(Objects.requireNonNull(it.behavior()).key());
                }
            }
        }
        candidates.keySet().removeAll(withoutAClass);
        onlyWhatHasWhatItRequires(candidates, requires);
        behaviorClasses.putAll(candidates);
    }

    /**
     * One the binding would write under a class's name.
     *
     * @param what     what it is, as a refusal says it
     * @param behavior the behavior whose class it is, or null where it is not a behavior's
     * @param stands   whether the binding cannot go without it: a class every binding writes or a
     *                 type's, or the class the rows of a behavior are read through. One that does
     *                 not stand is left out where another has its name.
     */
    private record Claim(String what, @Nullable BehaviorClass behavior, boolean stands) {
    }

    /** Why the binding cannot go without the class of {@code it}, as the end of a refusal. */
    private static String readThroughItsClass(BehaviorClass it) {
        return "; the rows behavior `" + it.key()
                + "` is held to are read through that class and nowhere else";
    }

    /** Leaves out of {@code candidates} each that requires one not among them, and so on up. */
    private static void onlyWhatHasWhatItRequires(Map<String, BehaviorClass> candidates,
                                                  Map<String, List<Manifest.Required>> requires) {
        boolean dropped = true;
        while (dropped) {
            dropped = candidates.values().removeIf(it -> requires.get(it.key()).stream()
                    .anyMatch(required -> !candidates.containsKey(required.key())));
        }
    }

    /**
     * Every class the binding writes for {@code module} whatever else it writes, each with what it
     * is: the three it always may, and each type's. Two of them that are one name are refused, since
     * each is what the model or the binding cannot go without.
     */
    private List<Map.Entry<String, String>> coreClasses(Manifest.Module module) {
        // A list and not a map: two of these under one name is what claiming them refuses, and a
        // map would keep one of the two.
        List<Map.Entry<String, String>> classes = new ArrayList<>();
        classes.add(Map.entry("Behaviors", "the generated `Behaviors`"));
        classes.add(Map.entry("Values", "the generated `Values`"));
        classes.add(Map.entry("Injections", "the generated `Injections`"));
        for (Declaration declaration : module.declarations()) {
            Declared it = declared.get(module.name() + "." + declaration.name());
            classes.add(Map.entry(it.name(), "type `" + it.key() + "`"));
            if (declaration instanceof Declaration.Sum sum) {
                classes.add(Map.entry(it.name() + "Codec", "the codec of `" + it.key() + "`"));
                if (opaque(sum)) {
                    classes.add(Map.entry(it.name() + "Value",
                            "a value of `" + it.key() + "` no class names"));
                }
            }
        }
        return classes;
    }

    // ---------------------------------------------------------------------------------------------
    // What a model type crosses as.

    /** How a value crosses in a function of {@code module}'s. */
    private Crossings in(String module) {
        return new Crossings(modules.get(module));
    }

    /**
     * How a value crosses in the functions one module hands it across in, as PHP holds it: the
     * shape the manifest says it crosses in, and whether PHP has a way to hold what crosses in that
     * shape. Every way this generator asks how a type crosses goes through one of these, so none of
     * them can be asked without saying whose function the value crosses in, which is whose lists
     * and function values it is built and called through.
     *
     * <p>What this adds to the shape is what PHP cannot hold: a value of a declared type this
     * binding has no class for, and a union no declaration names anywhere but where PHP hands one
     * over whole, as the class of one of its members, or is told its case by a behavior.
     */
    private final class Crossings {

        private final Manifest.Module module;

        Crossings(Manifest.Module module) {
            this.module = module;
        }

        /**
         * How PHP hands the library a value of {@code type} in {@code shape}, or null where it has
         * no way to: a pair of a type and a shape this binding knows no way to hold, as well as
         * one it knows is beyond PHP. Which shape a type crosses in is the manifest's to say, and
         * a pair made otherwise than this binding knows is one it does not bind rather than one it
         * refuses the manifest over.
         *
         * <p>What this binding holds a leaf as is its own capability, said once: a primitive as
         * {@link Whole#primitive} says, and a value of a declared type or of a union as the object
         * of a generated class, whose handle crosses as a {@code VALUE} and as nothing else. That is
         * what PHP holds and not how the model crosses: a declared type the manifest says crosses
         * otherwise is one this binding does not bind.
         *
         * <p>What is made is held to the shape the manifest says ({@link #agreeing}), so a way of
         * holding a value that does not cross as the manifest says is this binding's own mistake,
         * found where it is made rather than at a call.
         */
        @Nullable Given given(ValueCrossing value) {
            return agreeing(heldGiven(value), value.shape());
        }

        private @Nullable Given heldGiven(ValueCrossing value) {
            return switch (value) {
                case ValueCrossing.Primitive it -> Whole.primitive(it.type().primitive(), it.word());
                case ValueCrossing.Handle it -> it.word() == Word.VALUE
                        ? whole(it.type().module(), it.type().name()) : null;
                case ValueCrossing.Union it -> {
                    List<Member> members = it.word() == Word.VALUE ? members(it.type()) : null;
                    yield members == null ? null : new OneOf(it.type(), members);
                }
                case ValueCrossing.Optional it -> given(it.of()) instanceof Given of
                        ? new GivenOptional(of) : null;
                case ValueCrossing.Tuple it -> givens(it.members()) instanceof List<Given> members
                        ? new GivenTuple(members) : null;
                case ValueCrossing.Listed it -> it.crosses(Manifest.Way.GIVEN)
                        && given(it.element()) instanceof Given element
                        ? new GivenList(element, it.crossing()) : null;
                case ValueCrossing.FunctionValue it -> it.crosses(Manifest.Way.GIVEN)
                        && receiveds(it.takes()) instanceof List<Received> takes
                        && given(it.answers()) instanceof Given answers
                        ? hosted(takes, answers, it.crossing()) : null;
            };
        }

        /**
         * How the library hands PHP a value of {@code type} in {@code shape}, or null where it has
         * no way to, for the reasons {@link #given} has none. A union no declaration names is
         * handed to PHP only as a behavior's answer, which says which case it is. A leaf is held as
         * {@link #given} says, and what is made is held to the shape the manifest says the same way.
         */
        @Nullable Received received(ValueCrossing value) {
            return agreeing(heldReceived(value), value.shape());
        }

        private @Nullable Received heldReceived(ValueCrossing value) {
            return switch (value) {
                case ValueCrossing.Primitive it -> Whole.primitive(it.type().primitive(), it.word());
                case ValueCrossing.Handle it -> it.word() == Word.VALUE
                        ? whole(it.type().module(), it.type().name()) : null;
                case ValueCrossing.Union it -> null;
                case ValueCrossing.Optional it -> received(it.of()) instanceof Received of
                        ? new ReceivedOptional(of) : null;
                case ValueCrossing.Tuple it -> receiveds(it.members()) instanceof List<Received> members
                        ? new ReceivedTuple(members) : null;
                case ValueCrossing.Listed it -> it.crosses(Manifest.Way.HANDED)
                        && received(it.element()) instanceof Received element
                        ? new ReceivedList(element, it.crossing()) : null;
                case ValueCrossing.FunctionValue it -> it.crosses(Manifest.Way.HANDED)
                        && givens(it.takes()) instanceof List<Given> takes
                        && received(it.answers()) instanceof Received answers
                        ? new ReceivedFunction(takes, answers, it.crossing(), bindingClass()) : null;
            };
        }

        /**
         * {@code made}, where it crosses in {@code shape}: what this binding makes of a value is
         * held to the shape the manifest says the value crosses in, since PHP hands over and reads
         * the words of that shape and of no other. Made crossing otherwise, it would be a call made
         * with words the library does not take, which is this binding's mistake and not the
         * manifest's.
         *
         * @throws IllegalStateException where {@code made} crosses in another shape
         */
        private static <C extends Crossing> @Nullable C agreeing(@Nullable C made, Shape shape) {
            if (made != null && !made.shape().equals(shape)) {
                throw new IllegalStateException("this binding holds a value crossing as " + shape
                        + " as what crosses as " + made.shape());
            }
            return made;
        }

        /**
         * How the library hands PHP what a behavior answers, or null where it has no way to: a
         * union no declaration names as the class of the case the library says a value is, and
         * anything else as a value of its type is handed.
         *
         * <p>Each case is made as its own class where it has one, and otherwise as a value of the
         * member it is a case of, whose codec decides again: a case the model keeps has no class,
         * and is still a value of the sum the union names. A case neither way is a union PHP cannot
         * be handed.
         */
        @Nullable Received received(Manifest.Answer answer, ValueCrossing value, String what) {
            if (!(answer.type() instanceof Type.Union union)) {
                return received(value);
            }
            // Held as the object of the class of the case it is, whose handle crosses as a
            // `VALUE`, as a value of a union PHP hands over is.
            if (!(value instanceof ValueCrossing.Union crossing) || crossing.word() != Word.VALUE) {
                return null;
            }
            Manifest.UnionAnswer told = Objects.requireNonNull(answer.union());
            List<Member> members = members(union);
            if (members == null || told.which() == null) {
                return null;
            }
            List<Member> made = new ArrayList<>();
            for (Case of : told.cases()) {
                Member it = switch (of) {
                    case Case.Declared d -> {
                        Whole whole = caseClass(of);
                        if (whole == null) {
                            whole = memberHolding(union, of);
                        }
                        yield whole == null ? null : new Member(whole, null);
                    }
                    case Case.Primitive p -> carried(p);
                    case Case.Language l -> null;
                };
                if (it == null) {
                    return null;
                }
                made.add(it);
            }
            return agreeing(new Told(told.which(), members.stream().map(it -> it.whole().phpType())
                    .collect(Collectors.joining("|")), made, quotedInSingle("`" + what + "`")), value.shape());
        }

        /**
         * How PHP hands over each of {@code types} in its shape, or null where any of them has no
         * way, or the two say different counts.
         */
        @Nullable List<Given> givens(List<ValueCrossing> values) {
            List<Given> crossings = new ArrayList<>();
            for (ValueCrossing value : values) {
                Given crossing = given(value);
                if (crossing == null) {
                    return null;
                }
                crossings.add(crossing);
            }
            return crossings;
        }

        /**
         * How PHP is handed each of {@code types} in its shape, or null where any of them has no
         * way, or the two say different counts.
         */
        @Nullable List<Received> receiveds(List<ValueCrossing> values) {
            List<Received> crossings = new ArrayList<>();
            for (ValueCrossing value : values) {
                Received crossing = received(value);
                if (crossing == null) {
                    return null;
                }
                crossings.add(crossing);
            }
            return crossings;
        }
    }

    /**
     * A function value taking {@code takes} and answering {@code answers} as PHP holds each, called
     * and made through {@code crossing}, with the slot the binding keeps for a closure of its type:
     * the one already kept where the type is one asked for before, compared as what it is and not
     * as it is written out, and otherwise a new one, named after the function making a value of the
     * shape and its place among the types crossing in that shape.
     */
    private GivenFunction hosted(List<Received> takes, Given answers,
                                 Manifest.FunctionCrossing crossing) {
        List<Object> type = List.of(takes, answers, crossing);
        GivenFunction kept = hosting.get(type);
        if (kept != null) {
            return kept;
        }
        long before = hosting.values().stream().filter(it -> it.crossing().equals(crossing)).count();
        GivenFunction made = new GivenFunction(takes, answers, crossing, bindingClass(),
                java.util.Objects.requireNonNull(crossing.make()).implement() + "#" + before);
        hosting.put(type, made);
        return made;
    }

    /**
     * How PHP holds a value that is one word of the library's, of the declared type {@code
     * module.name}, as the class generated for it, or null where there is none.
     */
    private @Nullable Whole whole(String module, String name) {
        Declared it = declared.get(module + "." + name);
        if (it == null) {
            return null;
        }
        return it.declaration() instanceof Declaration.Sum
                ? Whole.sum(it.fqcn(), it.codec()) : Whole.product(it.fqcn());
    }

    /**
     * What each member of {@code union} crosses as, or null where PHP has no way to hold one: a
     * declared type as its class, a primitive as PHP's own type carried into the union, and a case
     * the language gives no way, since no class of this binding's is one.
     */
    private @Nullable List<Member> members(Type.Union union) {
        List<Member> members = new ArrayList<>();
        for (Case member : union.cases()) {
            Member it = switch (member) {
                case Case.Declared d -> whole(d.module(), d.name()) instanceof Whole w
                        ? new Member(w, null) : null;
                case Case.Primitive p -> carried(p);
                case Case.Language l -> null;
            };
            if (it == null) {
                return null;
            }
            members.add(it);
        }
        return members;
    }

    /**
     * A primitive case as PHP's own type for it, made and read through what the manifest names
     * for it, or null where PHP has none. Said for every primitive of a union that crosses, which
     * the manifest was refused for leaving out, so a missing one is never read here as PHP having
     * no way to hold it.
     */
    private @Nullable Member carried(Case.Primitive of) {
        Manifest.CaseCrossing crossing = manifest.crossing(of);
        Word held = crossing.holds();
        Whole whole = held == null ? null : Whole.primitive(of.primitive(), held);
        return whole == null ? null : new Member(whole, crossing);
    }

    /** The first member of {@code union} that is a sum {@code of} is a case of. */
    private @Nullable Whole memberHolding(Type.Union union, Case of) {
        if (!(of instanceof Case.Declared leaf)) {
            return null;
        }
        for (Case member : union.cases()) {
            if (member instanceof Case.Declared d
                    && declared.get(d.module() + "." + d.name()) instanceof Declared it
                    && it.declaration() instanceof Declaration.Sum sum
                    && cases(sum).contains(leaf.module() + "." + leaf.name())) {
                return Whole.sum(it.fqcn(), it.codec());
            }
        }
        return null;
    }


    // ---------------------------------------------------------------------------------------------
    // A module.

    private void module(Manifest.Module module) throws IOException {
        String namespace = PhpNames.moduleNamespace(root, module.name());
        PhpNames.Claimed classes = PhpNames.Claimed.classes("namespace " + namespace);
        coreClasses(module).forEach(it -> classes.claim(it.getKey(), it.getValue()));
        // Each left with a name no other class here is ({@link #classes}), so these never refuse.
        for (BehaviorClass it : behaviorClasses.values()) {
            if (it.module().equals(module.name())) {
                classes.claim(it.className(), "the class of behavior `" + it.key() + "`");
            }
        }

        for (Declaration declaration : module.declarations()) {
            Declared it = declared.get(module.name() + "." + declaration.name());
            switch (declaration) {
                case Declaration.Sum sum -> sum(it, sum);
                default -> valueClass(it);
            }
        }
        behaviors(module, namespace);
        values(module, namespace);
        injections(module, namespace);
        for (Manifest.Injection injection : module.injections()) {
            BehaviorClass it = behaviorClasses.get(module.name() + "." + injection.name());
            if (it != null) {
                injectedClass(module, injection, it);
            }
        }
    }

    /**
     * Whether a value of {@code sum} can be one no generated class names: where the library says
     * nothing of which case a value is, or where a case is one the model keeps or a host has no
     * class for.
     */
    private boolean opaque(Declaration.Sum sum) {
        return sum.which() == null || sum.cases().stream().anyMatch(it -> caseClass(it) == null);
    }

    /**
     * The class a value that is {@code of} is made as, or null where no generated class is one: a
     * case the model keeps, a primitive or a language's case, or a declared type of another sum.
     * The one answer both to whether a sum needs a class for values no other class names and to
     * which class each of its cases is made as.
     */
    private @Nullable Whole caseClass(Case of) {
        return of instanceof Case.Declared d && whole(d.module(), d.name()) instanceof Whole w
                && w.kind() == Whole.Kind.PRODUCT ? w : null;
    }

    /** Every sum {@code key} is a case of. */
    private List<Declared> sumsOf(String key) {
        return declared.values().stream()
                .filter(it -> it.declaration() instanceof Declaration.Sum sum
                        && cases(sum).contains(key))
                .toList();
    }

    private static Set<String> cases(Declaration.Sum sum) {
        return sum.cases().stream().map(it -> it.module() + "." + it.name())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Of {@code sums}, the ones no other of them already stands for: a sum whose cases are all
     * cases of another is written as extending it, so naming both says one twice.
     */
    private static List<Declared> narrowest(List<Declared> sums) {
        return sums.stream().filter(wide -> sums.stream().noneMatch(narrow -> narrow != wide
                && strictlyWithin(narrow, wide))).toList();
    }

    private static boolean strictlyWithin(Declared narrow, Declared wide) {
        Set<String> in = cases((Declaration.Sum) narrow.declaration());
        Set<String> of = cases((Declaration.Sum) wide.declaration());
        return of.containsAll(in) && !in.equals(of);
    }

    // ---------------------------------------------------------------------------------------------
    // A product, a newtype or a unit.

    private void valueClass(Declared it) throws IOException {
        if (it.declaration() instanceof Declaration.Sum) {
            throw new IllegalStateException("a sum has no class");
        }
        List<Manifest.Field> fields = it.declaration().fields();
        Manifest.@Nullable Construct construct = Declaration.built(it.declaration());

        PhpNames.Claimed members = PhpNames.Claimed.methods("class " + it.fqcn());
        for (String fixed : List.of("__construct", "nativeHandle", "of", "decode", "encode")) {
            members.claim(fixed, "the generated `" + fixed + "`");
        }
        for (Manifest.Field field : fields) {
            members.claim(PhpNames.memberName(field.name(), "field `" + it.key() + "." + field.name()
                    + "`"), "field `" + field.name() + "`");
        }

        // A sum's interface is a NativeValue already, so a case of one names only the sums.
        List<String> implemented = new ArrayList<>();
        narrowest(sumsOf(it.key())).forEach(sum -> implemented.add(sum.fqcn()));
        if (implemented.isEmpty()) {
            implemented.add(RUNTIME + "NativeValue");
        }

        StringBuilder php = header(it.namespace());
        php.append(doc("", "A value of `" + it.key() + "`, held where the library made it."));
        php.append("final readonly class ").append(it.name()).append(" implements ")
                .append(String.join(", ", implemented)).append("\n{\n");
        php.append(handleMembers());
        if (construct != null) {
            of(php, it, fields, construct);
        }
        decode(php, it, it.declaration().decode(), it.declaration().decodeHost(), it.fqcn(),
                "new " + it.fqcn() + "($session->held($value))");
        for (Manifest.Field field : fields) {
            getter(php, it, field);
        }
        Function encode = it.declaration().encode();
        if (encode != null) {
            php.append("""

                        /** This value in the external form of `%s`. */
                        public function encode(): string
                        {
                            $value = $this->handle->read();
                            $session = $this->handle->session();
                            return $session->text($session->ffi()->%s($value));
                        }
                    """.formatted(it.key(), encode.name()));
        }
        php.append("}\n");
        file(it.namespace(), it.name(), php);
    }

    private static String handleMembers() {
        return """
                    /** @internal */
                    public function __construct(private \\Souther\\Runtime\\NativeHandle $handle)
                    {
                    }

                    /** @internal */
                    public function nativeHandle(): \\Souther\\Runtime\\NativeHandle
                    {
                        return $this->handle;
                    }
                """;
    }

    /**
     * What a function of the binding finds the session it is called in with: the innermost run
     * going of its library, which the generated {@code Binding} answers.
     */
    private String innermost() {
        return bindingClass() + "::session()";
    }

    /** The binding this generator writes, as PHP names the class. */
    private String bindingClass() {
        return "\\" + root + "\\Binding";
    }

    /** The static constructor: the value, or the invariant it does not hold as an issue. */
    private void of(StringBuilder php, Declared it, List<Manifest.Field> fields,
                    Manifest.Construct construct) {
        List<Given> crossings = in(it.module())
                .givens(construct.takes());
        if (crossings == null) {
            return;
        }
        PhpNames.Claimed claimed = PhpNames.Claimed.parameters(it.fqcn() + "::of");
        List<String> names = new ArrayList<>();
        for (Manifest.Field field : fields) {
            String what = "field `" + it.key() + "." + field.name() + "`";
            names.add(claimed.claim(PhpNames.parameterName(field.name(), what), what));
        }
        String session = PhpNames.freeOf("session", names);
        String ffi = PhpNames.freeOf("ffi", names);
        String made = PhpNames.freeOf("reading", names);
        String status = PhpNames.freeOf("status", names);

        List<String> parameters = new ArrayList<>();
        // An optional takes null where nothing after it has to be named: PHP reads a default
        // before a parameter that has none as a mistake.
        int defaulted = crossings.size();
        while (defaulted > 0 && crossings.get(defaulted - 1).nullable()) {
            defaulted--;
        }
        List<String> given = new ArrayList<>();
        for (int at = 0; at < crossings.size(); at++) {
            Given crossing = crossings.get(at);
            parameters.add(crossing.phpType() + " $" + names.get(at)
                    + (at >= defaulted ? " = null" : ""));
            given.addAll(crossing.given("$" + names.get(at), "$" + session));
        }
        given.add("\\FFI::addr($" + made + ")");
        StringBuilder described = new StringBuilder();
        for (int at = 0; at < crossings.size(); at++) {
            described.append(paramLine(crossings.get(at), names.get(at)));
        }
        php.append("""

                    /**
                     * A value of `%s`, or the issue where what is handed over does not hold what the
                     * type states: the one `decode` answers for the same value.
                     *
                %s     * @return \\Raoh\\Result<%s>
                     */
                    public static function of(%s): \\Raoh\\Result
                    {
                        $%s = %s;
                        $%s = $%s->call();
                        $%s = $%s->new('%s');
                        $%s = $%s->%s(%s);
                        return $%s->decoded($%s, $%s,
                            static fn (\\FFI\\CData $value): %s => new %s($%s->held($value)));
                    }
                """.formatted(it.key(), described, it.fqcn(), String.join(", ", parameters),
                session, innermost(), ffi, session, made, ffi,
                Crossing.storage(construct.function().takes().getLast().word()), status, ffi,
                construct.function().name(), String.join(", ", given), session, status, made,
                it.fqcn(), it.fqcn(), session));
    }

    /**
     * Reading a value of the type: out of text in its external form ({@code decode}), and out of a
     * PHP value ({@code decoder}).
     *
     * <p>Two functions of the library's and not one. Text says of every container whether it is an
     * object or an array; a PHP array does not, since a list is the array keyed by its indices and
     * the empty list is the empty array. So a PHP value is handed over through the library's reading
     * of a host's value ({@code decodeHost}), which takes a map keyed by its indices as an array
     * where the declaration holds one, and never through text it would have to be guessed into.
     */
    private void decode(StringBuilder php, Declared it, @Nullable Function decode,
                        @Nullable Function decodeHost, String answers, String made) {
        if (decode == null && decodeHost == null) {
            return;
        }
        if (decode == null || decodeHost == null) {
            throw new IllegalStateException("the manifest says `" + it.key() + "` is read out of"
                    + (decode == null ? " a host's value and not out of text"
                    : " text and not out of a host's value") + ", and the two are emitted together");
        }
        php.append("""

                    /**
                     * A value of `%s` read out of its external form, or the issues found in it.
                     *
                     * @return \\Raoh\\Result<%s>
                     */
                    public static function decode(string $json): \\Raoh\\Result
                    {
                %s
                    }

                    /**
                     * A raoh-php decoder of `%s`, to compose with a host's own: what it is handed is a
                     * PHP value, read as a value of the type, and what is wrong in it is an issue at
                     * the path the decoder is reached at. An array is read as whatever the position
                     * holds, an object or a list, as PHP makes no difference between the two where
                     * the array is empty or keyed by its indices.
                     *
                     * @return \\Raoh\\Decoder<mixed, %s>
                     */
                    public static function decoder(): \\Raoh\\Decoder
                    {
                        return %s::decoder(static function (string $json): \\Raoh\\Result {
                %s
                        });
                    }
                """.formatted(it.key(), answers, reading(decode, "        ", answers, made), it.key(),
                answers, RUNTIME + "Session", reading(decodeHost, "            ", answers, made)));
    }

    /**
     * The body that reads `$json` through {@code function}, one of a type's two readings, and
     * answers what the reading came to: written once for both, each line indented by {@code indent}.
     */
    private String reading(Function function, String indent, String answers, String made) {
        return """
                $session = %s;
                $ffi = $session->call();
                $reading = $ffi->new('%s');
                $status = $ffi->%s($session->bytes($json), \\strlen($json), \\FFI::addr($reading));
                return $session->decoded($status, $reading,
                    static fn (\\FFI\\CData $value): %s => %s);""".formatted(innermost(),
                Crossing.storage(function.takes().getLast().word()), function.name(), answers, made)
                .lines().map(line -> indent + line)
                .collect(Collectors.joining("\n"));
    }

    private void getter(StringBuilder php, Declared it, Manifest.Field field) {
        // Whether there is a reader first: a field with none is one no function hands across, and
        // nothing is asked of how it would cross.
        Manifest.Read read = field.read().available();
        if (read == null) {
            return;
        }
        Received crossing = in(it.module()).received(read.answers());
        if (crossing == null) {
            return;
        }
        List<Word> words = crossing.words();
        StringBuilder body = new StringBuilder();
        List<String> rooms = new ArrayList<>();
        List<String> handed = new ArrayList<>(List.of("$value"));
        for (int at = 0; at < words.size(); at++) {
            String room = "$room" + (words.size() == 1 ? "" : at);
            rooms.add(room);
            handed.add("\\FFI::addr(" + room + ")");
            body.append(room).append(" = $ffi->new('").append(Crossing.storage(words.get(at)))
                    .append("');\n        ");
        }
        body.append("$ffi->").append(read.function().name()).append("(")
                .append(String.join(", ", handed)).append(");\n        return ")
                .append(crossing.of(crossing.fromRooms(rooms), "$session")).append(";");
        php.append("\n").append(docLines(List.of("The `" + field.name() + "` of this value."),
                List.of(), crossing));
        php.append("""
                    public function %s(): %s
                    {
                        $value = $this->handle->read();
                        $session = $this->handle->session();
                        $ffi = $session->ffi();
                        %s
                    }
                """.formatted(field.name(), crossing.phpType(), body));
    }

    // ---------------------------------------------------------------------------------------------
    // A sum.

    private void sum(Declared it, Declaration.Sum sum) throws IOException {
        List<String> extended = new ArrayList<>();
        List<Declared> wider = declared.values().stream()
                .filter(other -> other.declaration() instanceof Declaration.Sum
                        && strictlyWithin(it, other))
                .toList();
        narrowest(wider).forEach(other -> extended.add(other.fqcn()));
        if (extended.isEmpty()) {
            extended.add(RUNTIME + "NativeValue");
        }
        StringBuilder face = header(it.namespace());
        face.append(doc("", "A value of `" + it.key() + "`: one of its cases, each a class of its own. "
                + it.name() + "Codec reads and writes it in the sum's external form."));
        face.append("interface ").append(it.name()).append(" extends ")
                .append(String.join(", ", extended)).append("\n{\n}\n");
        file(it.namespace(), it.name(), face);

        boolean opaque = opaque(sum);
        if (opaque) {
            StringBuilder value = header(it.namespace());
            value.append(doc("", "A value of `" + it.key() + "` that is a case no generated class"
                    + " names: one the model keeps, or one a host has no class for."));
            value.append("final readonly class ").append(it.name()).append("Value implements ")
                    .append(it.fqcn()).append("\n{\n").append(handleMembers()).append("}\n");
            file(it.namespace(), it.name() + "Value", value);
        }

        StringBuilder codec = header(it.namespace());
        codec.append(doc("", "Reads a value of `" + it.key() + "` into the class of the case it is,"
                + " and reads and writes the sum's external form."));
        codec.append("final class ").append(it.name()).append("Codec\n{\n");
        codec.append("""
                    private function __construct()
                    {
                    }
                """);
        String cases;
        if (sum.which() == null) {
            cases = "        return new " + it.opaque() + "($session->held($value));";
        } else {
            StringBuilder arms = new StringBuilder();
            for (int at = 0; at < sum.cases().size(); at++) {
                Whole made = caseClass(sum.cases().get(at));
                String arm = made != null ? made.of(List.of("$value"), "$session")
                        : "new " + it.opaque() + "($session->held($value))";
                arms.append("            ").append(at).append(" => ").append(arm).append(",\n");
            }
            cases = "        return match ($session->ffi()->" + sum.which().name() + "($value)) {\n"
                    + arms
                    + "            default => throw new \\LogicException('the library answered a case"
                    + " `" + it.key() + "` does not have'),\n        };";
        }
        codec.append("""

                    /** @internal The value at `$value` as the class of the case it is. */
                    public static function wrap(\\Souther\\Runtime\\Session $session, \\FFI\\CData $value): %s
                    {
                %s
                    }
                """.formatted(it.fqcn(), cases));
        decode(codec, it, sum.decode(), sum.decodeHost(), it.fqcn(),
                it.codec() + "::wrap($session, $value)");
        Function encode = sum.encode();
        if (encode != null) {
            codec.append("""

                        /** `$value` in the external form of `%s`, which says which case it is. */
                        public static function encode(%s $value): string
                        {
                            $handle = $value->nativeHandle();
                            $held = $handle->read();
                            $session = $handle->session();
                            return $session->text($session->ffi()->%s($held));
                        }
                    """.formatted(it.key(), it.fqcn(), encode.name()));
        }
        codec.append("}\n");
        file(it.namespace(), it.name() + "Codec", codec);
    }

    // ---------------------------------------------------------------------------------------------
    // Behaviors and values.

    private void behaviors(Manifest.Module module, String namespace) throws IOException {
        StringBuilder functions = new StringBuilder();
        PhpNames.Claimed members = PhpNames.Claimed.methods("class " + namespace + "\\Behaviors");
        members.claim("__construct", "the generated `__construct`");
        for (Manifest.Behavior behavior : module.behaviors()) {
            Manifest.Call call = behavior.call().available();
            if (call == null) {
                continue;
            }
            Crossings crossings = in(module.name());
            List<Given> takes = crossings.givens(call.crossings().takes());
            Received answers = crossings.received(behavior.answers(), call.crossings().answers(),
                    module.name() + "." + behavior.name());
            if (takes == null || answers == null) {
                continue;
            }
            String what = "behavior `" + module.name() + "." + behavior.name() + "`";
            members.claim(PhpNames.memberName(behavior.name(), what), what);
            PhpNames.Claimed claimed = PhpNames.Claimed.parameters(what);
            List<String> names = switch (behavior.parameters()) {
                case Manifest.Parameters.Named named -> named.parameters().stream()
                        .map(it -> claimed.claim(PhpNames.parameterName(it.name(),
                                "parameter `" + it.name() + "` of " + what),
                                "parameter `" + it.name() + "`"))
                        .toList();
                case Manifest.Parameters.Positional positional ->
                        PhpNames.positional(positional.types().size());
            };
            String session = PhpNames.freeOf("session", names);
            String requirements = requiresOf(module.name() + "." + behavior.name()).isEmpty() ? "null"
                    : bindingClass() + "::in($" + session + "->library())->requirementsOf($" + session
                    + ", '" + quotedInSingle(module.name() + "." + behavior.name()) + "')";
            functions.append(call(what, "public static function " + behavior.name(), names, takes,
                    answers, call.function(), requirements));
            BehaviorClass it = behaviorClasses.get(module.name() + "." + behavior.name());
            if (it != null) {
                behaviorClass(it, behavior, names, takes, answers);
            }
        }
        if (functions.isEmpty()) {
            return;
        }
        StringBuilder php = header(namespace);
        php.append(doc("", "The behaviors `" + module.name() + "` publishes, each called in the"
                + " innermost run going and answering its value, or throwing where the computation"
                + " ends without one."));
        php.append("final class Behaviors\n{\n");
        php.append("""
                    private function __construct()
                    {
                    }
                """);
        php.append(functions).append("}\n");
        file(namespace, "Behaviors", php);
    }

    private void values(Manifest.Module module, String namespace) throws IOException {
        StringBuilder functions = new StringBuilder();
        PhpNames.Claimed members = PhpNames.Claimed.methods("class " + namespace + "\\Values");
        members.claim("__construct", "the generated `__construct`");
        for (Manifest.PublishedValue value : module.values()) {
            Manifest.Call read = value.read().available();
            if (read == null) {
                continue;
            }
            Received answers = in(module.name()).received(read.crossings().answers());
            if (answers == null) {
                continue;
            }
            String what = "value `" + module.name() + "." + value.name() + "`";
            members.claim(PhpNames.memberName(value.name(), what), what);
            functions.append(call(what, "public static function " + value.name(), List.of(),
                    List.of(), answers, read.function(), null));
        }
        if (functions.isEmpty()) {
            return;
        }
        StringBuilder php = header(namespace);
        php.append(doc("", "The values `" + module.name() + "` publishes, each read in the innermost"
                + " run going."));
        php.append("final class Values\n{\n");
        php.append("""
                    private function __construct()
                    {
                    }
                """);
        php.append(functions).append("}\n");
        file(namespace, "Values", php);
    }

    /**
     * A function, declared as {@code declared}, calling {@code function} in the innermost run going
     * and answering what it wrote. {@code requirements} is what a behavior is called with first, as
     * PHP works it out in that run, and null for a value, which is called with nothing more.
     */
    private String call(String what, String declared, List<String> names, List<Given> takes,
                        Received answers, Function function, @Nullable String requirements) {
        List<Word> rooms = answers.words();
        String session = PhpNames.freeOf("session", names);
        Set<String> taken = new HashSet<>(names);
        taken.add(session);
        String ffi = PhpNames.freeOf("ffi", taken);
        taken.add(ffi);
        String status = PhpNames.freeOf("status", taken);
        taken.add(status);
        List<String> roomNames = new ArrayList<>();
        for (int at = 0; at < rooms.size(); at++) {
            String room = PhpNames.freeOf(at == 0 && rooms.size() == 1 ? "answer" : "answer" + at,
                    taken);
            taken.add(room);
            roomNames.add(room);
        }

        List<String> parameters = new ArrayList<>();
        List<String> given = new ArrayList<>();
        if (requirements != null) {
            given.add(requirements);
        }
        for (int at = 0; at < takes.size(); at++) {
            parameters.add(takes.get(at).phpType() + " $" + names.get(at));
            given.addAll(takes.get(at).given("$" + names.get(at), "$" + session));
        }
        StringBuilder body = new StringBuilder();
        body.append("        $").append(session).append(" = ").append(innermost()).append(";\n");
        body.append("        $").append(ffi).append(" = $").append(session).append("->call();\n");
        for (int at = 0; at < rooms.size(); at++) {
            body.append("        $").append(roomNames.get(at)).append(" = $").append(ffi)
                    .append("->new('").append(Crossing.storage(rooms.get(at))).append("');\n");
            given.add("\\FFI::addr($" + roomNames.get(at) + ")");
        }
        body.append("        $").append(status).append(" = $").append(ffi).append("->")
                .append(function.name()).append("(").append(String.join(", ", given)).append(");\n");
        body.append("        $").append(session).append("->answered($").append(status).append(");\n");
        List<String> read = answers.fromRooms(roomNames.stream().map(it -> "$" + it).toList());
        body.append("        return ").append(answers.of(read, "$" + session)).append(";\n");
        List<String> described = new ArrayList<>();
        for (int at = 0; at < takes.size(); at++) {
            String line = paramLine(takes.get(at), names.get(at));
            if (!line.isEmpty()) {
                described.add(line.substring("     * ".length(), line.length() - 1));
            }
        }
        return "\n" + docLines(List.of("Calls " + what + "."), described, answers) + """
                    %s(%s): %s
                    {
                %s    }
                """.formatted(declared, String.join(", ", parameters), answers.phpType(), body);
    }

    // ---------------------------------------------------------------------------------------------
    // What a host implements.

    /** The implementations of a module's behaviors a host implements, for one run. */
    private void injections(Manifest.Module module, String namespace) throws IOException {
        List<String> parameters = new ArrayList<>();
        List<String> entries = new ArrayList<>();
        List<String> described = new ArrayList<>();
        PhpNames.Claimed claimed = PhpNames.Claimed.parameters(namespace + "\\Injections::of");
        for (Manifest.Injection injection : module.injections()) {
            if (adapter(module, injection) == null) {
                continue;
            }
            String what = "behavior `" + module.name() + "." + injection.name() + "`";
            String name = claimed.claim(PhpNames.parameterName(injection.name(), what), what);
            parameters.add("?callable $" + name + " = null");
            entries.add("'" + module.name() + "." + injection.name() + "' => $" + name);
            Crossings crossings = in(module.name());
            List<String> types = Objects.requireNonNull(crossings.receiveds(injection.crossings().takes())).stream()
                    .map(Crossing::phpDocType).toList();
            described.add("     * @param (callable(" + String.join(", ", types) + "): "
                    + Objects.requireNonNull(crossings.given(injection.crossings().answers())).phpDocType() + ")|null $" + name);
        }
        if (parameters.isEmpty()) {
            return;
        }
        StringBuilder php = header(namespace);
        php.append(doc("", "Implementations of the behaviors `" + module.name() + "` asks a host to"
                + " implement, handed to a run. Each is called in the innermost run going with what"
                + " the behavior takes; an exception it throws comes back out of the call into the"
                + " library that reached it."));
        php.append("final class Injections extends \\Souther\\Runtime\\Injections\n{\n");
        php.append("""
                    /**
                %s
                     */
                    public static function of(%s): self
                    {
                        $given = array_filter([%s], static fn (?callable $it): bool => $it !== null);
                        return new self(%s::class,
                            array_map(static fn (callable $it): \\Closure => \\Closure::fromCallable($it), $given));
                    }
                }
                """.formatted(String.join("\n", described), String.join(", ", parameters),
                String.join(", ", entries), bindingClass()));
        file(namespace, "Injections", php);
    }

    /**
     * What the runtime hands what C passes an implementation of {@code injection} through: PHP
     * values made of each word, the implementation called with them, and its answer written through
     * the room C handed over. Null where a host could not be handed what it takes or hand back
     * what it answers.
     */
    private @Nullable String adapter(Manifest.Module module, Manifest.Injection injection) {
        Crossings crossings = in(module.name());
        List<Received> takes = crossings.receiveds(injection.crossings().takes());
        Given answers = crossings.given(injection.crossings().answers());
        if (takes == null || answers == null) {
            return null;
        }
        return adapting(takes, answers, module.name() + "." + injection.name());
    }

    /**
     * What the runtime hands what C passes a function a host wrote through, the function taking
     * {@code takes} and answering {@code answers}: PHP values made of each word C handed over, the
     * implementation called with them, and what it answered written through the room C handed over,
     * word for word. What it was handed where it was laid out comes first, and the runtime takes it
     * off before this is handed the rest. {@code what} is what the function answers for, for the
     * error an answer of another type is.
     */
    private static String adapting(List<Received> takes, Given answers, String what) {
        List<String> arguments = new ArrayList<>();
        int at = 0;
        for (Received crossing : takes) {
            List<String> handed = new ArrayList<>();
            for (int word = 0; word < crossing.words().size(); word++) {
                handed.add("$handed[" + at++ + "]");
            }
            arguments.add(crossing.of(handed, "$session"));
        }
        StringBuilder written = new StringBuilder();
        List<String> given = answers.given("$answer", "$session");
        for (String word : given) {
            written.append("                    $handed[").append(at++).append("][0] = ").append(word)
                    .append(";\n");
        }
        return """
                static function (\\Souther\\Runtime\\Session $session, \\Closure $implementation, array $handed): void {
                                    $answer = $implementation(%s);
                                    if (!(%s)) {
                                        throw new \\TypeError('an implementation of %s answered other than %s');
                                    }
                %s                }""".formatted(String.join(", ", arguments), answers.holds("$answer"),
                quotedInSingle(what), quotedInSingle(answers.phpType()), written);
    }

    // ---------------------------------------------------------------------------------------------
    // A behavior as an application holds one.

    /**
     * The class an application extends to implement {@code injection}: an abstract {@code apply}
     * typed as the model says, which the library calls in the innermost run going, the way it calls
     * a closure handed to {@code Injections}, and the behavior's rows ({@link #rows}).
     */
    private void injectedClass(Manifest.Module module, Manifest.Injection injection,
                               BehaviorClass it) throws IOException {
        Crossings crossings = in(module.name());
        // Named as the model names them where PHP takes that: nothing else publishes these names,
        // and an override is not held to them.
        List<String> names = PhpNames.ownParameters(injection.parameters().stream()
                .map(Manifest.NamedParameter::name).toList(), "input");
        List<Received> takes = Objects.requireNonNull(crossings.receiveds(injection.crossings().takes()));
        Given answers = Objects.requireNonNull(crossings.given(injection.crossings().answers()));
        List<String> parameters = new ArrayList<>();
        List<String> described = new ArrayList<>();
        for (int at = 0; at < takes.size(); at++) {
            parameters.add(takes.get(at).phpType() + " $" + names.get(at));
            described.addAll(paramTag(takes.get(at), names.get(at)));
        }
        StringBuilder php = header(it.namespace());
        php.append(doc("", "What implements `" + it.key() + "`, which the library asks a host to"
                + " implement. An instance is handed to what is bound to it, and the library calls"
                + " its `apply` wherever what was bound to it reaches the behavior. `examples` lists"
                + " the rows the behavior is held to, and `evaluate` holds an instance to one."));
        php.append("abstract class ").append(it.className()).append("\n{\n");
        php.append(docLines(List.of("Answers `" + it.key() + "`, in the innermost run going. An"
                + " exception thrown here comes back out of the call into the library that reached"
                + " it."), described, answers));
        php.append("    abstract public function apply(").append(String.join(", ", parameters))
                .append("): ").append(answers.phpType()).append(";\n");
        php.append(rows(injection, it));
        php.append("}\n");
        file(it.namespace(), it.className(), php);
    }

    /**
     * What the class of {@code injection} lists its {@code example} rows through and evaluates one
     * of them through, against an implementation a host hands it: {@code examples}, in the order
     * the rows are written, and {@code evaluate}, which makes a capability of the implementation as
     * a run handed it would and calls the row's function with it. Both are final, so a host's own
     * method of either name is refused where its class is declared, rather than standing in for
     * what reads the model.
     *
     * <p>The rows are written out here, from the manifest, and not asked of the library: a data
     * provider is called before any test has loaded one. Each is keyed by what it names itself,
     * since a data provider's key is what a test runner reports a case as; a name the model writes
     * that is another row's too, which only a row named as an unnamed one is shown can be, is keyed
     * by where it stands as well, as a key is one case.
     */
    private String rows(Manifest.Injection injection, BehaviorClass it) {
        String behavior = quotedInSingle(it.key());
        Map<String, Long> shown = injection.examples().stream().collect(Collectors.groupingBy(
                example -> example.identity().shown(), Collectors.counting()));
        Set<String> keys = new HashSet<>(shown.keySet());
        StringBuilder rows = new StringBuilder();
        for (Manifest.Example example : injection.examples()) {
            String identity = example.identity().shown();
            String key = identity;
            if (shown.get(identity) > 1) {
                // And again where that is a name too: a key is one case, whatever the rows are named.
                do {
                    key = key + " (" + example.at() + ")";
                } while (!keys.add(key));
            }
            String name = example.identity() instanceof Manifest.RowIdentity.Named named
                    ? "'" + quotedInSingle(named.name()) + "'" : "null";
            // What the row is made as, and the one thing that kind is made of beside what every
            // row is: the function running it, or why nothing does.
            Map.Entry<String, String> made = switch (example.row()) {
                case Manifest.Row.Asserted asserted -> Map.entry("asserted",
                        asserted.run().available() instanceof Function run
                                ? "'" + run.name() + "'" : "null");
                case Manifest.Row.Owed owed -> Map.entry("owed", "'" + owed.run().name() + "'");
                case Manifest.Row.Unreproducible unreproducible -> Map.entry("unreproducible",
                        "'" + quotedInSingle(unreproducible.why()) + "'");
            };
            rows.append("            '").append(quotedInSingle(key)).append("' => [")
                    .append(RUNTIME).append("Row::").append(made.getKey()).append("(")
                    .append(bindingClass()).append("::class, '").append(behavior).append("', ")
                    .append(example.at()).append(", ").append(name).append(", '")
                    .append(quotedInSingle(identity)).append("', ").append(made.getValue())
                    .append(")],\n");
        }
        return """

                    /**
                     * The `example` rows of `%s`, in the order they are written, each keyed by what it
                     * names itself and held in an array of one, as a PHPUnit data provider hands a
                     * test its arguments. Each is evaluated against an implementation by `evaluate`.
                     *
                     * @return array<string, array{\\Souther\\Runtime\\Row}>
                     */
                    final public static function examples(): array
                    {
                        return [
                %s        ];
                    }

                    /**
                     * What `$implementation` answers `$row`, one of the rows `examples` lists, in the
                     * innermost run going: kept or not kept, as the library holds the answer to the row
                     * by the language's equality; answered, where the row's answer is owed; ended, where
                     * the run ended without an answer, the implementation's exception among them; or
                     * not run, where there is nothing to run. Each evaluation calls the implementation
                     * afresh, in whatever the world it answers out of holds by then.
                     */
                    final public static function evaluate(self $implementation, \\Souther\\Runtime\\Row $row): \\Souther\\Runtime\\RowOutcome
                    {
                        return $row->evaluate(%s::class, '%s', $implementation->apply(...));
                    }
                """.formatted(it.key(), rows, bindingClass(), behavior);
    }

    /**
     * The class an application binds {@code behavior} through and calls it on: {@code bind}, taking
     * an implementation of each behavior it requires, or {@code of} where it requires none, and
     * {@code apply}, calling it with the capabilities of what it was bound to.
     *
     * <p>{@code apply} is called in the caller's run, as every function a binding writes is, and
     * does not open a run of its own: what it answers is a value of the caller's run, and a run it
     * opened would have ended by the time the caller held it. The class is callable too, so an
     * application holding one calls it as it calls any PHP function.
     */
    private void behaviorClass(BehaviorClass it, Manifest.Behavior behavior, List<String> names,
                               List<Given> takes, Received answers) throws IOException {
        String session = PhpNames.freeOf("session", names);
        List<String> parameters = new ArrayList<>();
        List<String> arguments = new ArrayList<>();
        List<String> described = new ArrayList<>();
        for (int at = 0; at < takes.size(); at++) {
            parameters.add(takes.get(at).phpType() + " $" + names.get(at));
            arguments.add("$" + names.get(at));
            described.addAll(paramTag(takes.get(at), names.get(at)));
        }

        StringBuilder php = header(it.namespace());
        php.append(doc("", "`" + it.key() + "` as an application holds it: bound to an"
                + " implementation of each behavior it requires, which each call is made with."));
        php.append("final class ").append(it.className()).append("\n{\n");
        php.append("""
                    private function __construct(private readonly \\Souther\\Runtime\\Bound $bound)
                    {
                    }
                """);
        php.append(construction(it, behavior));
        php.append("""

                    /** @internal What this was bound to, for what requires it. */
                    public function bound(): \\Souther\\Runtime\\Bound
                    {
                        return $this->bound;
                    }
                """);
        php.append(call("`" + it.key() + "` with what this was bound to", "public function apply",
                names, takes, answers, Objects.requireNonNull(behavior.call().available()).function(),
                "$this->bound->requirements($" + session + ")"));
        php.append("\n");
        php.append(docLines(List.of("`apply`, for calling this as a function."), described, answers));
        php.append("""
                    public function __invoke(%s): %s
                    {
                        return $this->apply(%s);
                    }
                }
                """.formatted(String.join(", ", parameters), answers.phpType(),
                String.join(", ", arguments)));
        file(it.namespace(), it.className(), php);
    }

    /**
     * How an application makes {@code it}: {@code bind}, taking one implementation of each behavior
     * {@code behavior} requires, in order, or {@code of}, where it requires nothing. A behavior a host
     * implements stands as the instance handed over, and one constructed in turn as what it was
     * bound to.
     */
    private String construction(BehaviorClass it, Manifest.Behavior behavior) {
        List<Manifest.Required> requires = requiresOf(it.key());
        String bind = bindOf(it.key());
        if (requires.isEmpty()) {
            return """

                        /** `%s`, which requires nothing. */
                        public static function of(): self
                        {
                            return new self(\\Souther\\Runtime\\Bound::of(%s));
                        }
                    """.formatted(it.key(), bind);
        }
        // A requirement is its module and its name, and two of one name from two modules are two
        // requirements (a composition over `a.load` and `b.load`), so a parameter is named after
        // the name only where no other is, and after its place otherwise.
        List<String> names = PhpNames.ownParameters(
                requires.stream().map(Manifest.Required::name).toList(), "dependency");
        List<String> parameters = new ArrayList<>();
        List<String> handed = new ArrayList<>();
        handed.add(bind);
        for (int at = 0; at < requires.size(); at++) {
            Manifest.Required required = requires.get(at);
            BehaviorClass of = behaviorClasses.get(required.key());
            String name = names.get(at);
            parameters.add(of.fqcn() + " $" + name);
            handed.add(of.injected()
                    ? "\\Souther\\Runtime\\Implemented::by(" + bindingClass() + "::class, '"
                            + quotedInSingle(required.key()) + "', $" + name + "->apply(...))"
                    : "$" + name + "->bound()");
        }
        return """

                    /** `%s`, bound to an implementation of each behavior it requires. */
                    public static function bind(%s): self
                    {
                        return new self(\\Souther\\Runtime\\Bound::of(%s));
                    }
                """.formatted(it.key(), String.join(", ", parameters), String.join(", ", handed));
    }

    /**
     * The {@code @param} tag of a docblock for {@code crossing} under {@code name}, where the
     * docblock says more of it than its PHP type does, and none where it does not.
     */
    private static List<String> paramTag(Crossing crossing, String name) {
        return crossing.phpDocType().equals(crossing.phpType()) ? List.of()
                : List.of("@param " + crossing.phpDocType() + " $" + name);
    }

    // ---------------------------------------------------------------------------------------------
    // The binding, and loading it.

    private void binding() throws IOException {
        StringBuilder slots = new StringBuilder();
        StringBuilder constructions = new StringBuilder();
        List<String> injected = new ArrayList<>();
        for (Manifest.Module module : manifest.modules()) {
            for (Manifest.Injection injection : module.injections()) {
                injected.add("'" + quotedInSingle(module.name() + "." + injection.name()) + "'");
                String adapter = adapter(module, injection);
                if (adapter == null) {
                    continue;
                }
                slots.append("            '").append(module.name()).append('.')
                        .append(injection.name()).append("' => new \\Souther\\Runtime\\InjectionSlot(")
                        .append("$library, '").append(injection.implementation().type()).append("', '")
                        .append(injection.implement()).append("',\n                ").append(adapter)
                        .append("),\n");
            }
            // Every behavior a host constructs, whether or not it calls it by name: a behavior the
            // module keeps that a published one depends on has no function and no class here, and
            // is built all the same where the published one is called.
            for (Manifest.Construction construction : module.constructions()) {
                String key = module.name() + "." + construction.name();
                String requires = construction.requires().stream()
                        .map(it -> "'" + quotedInSingle(it.key()) + "'")
                        .collect(Collectors.joining(", ", "[", "]"));
                constructions.append("        '").append(quotedInSingle(key)).append("' => [")
                        .append(bindOf(key)).append(", ").append(requires).append("],\n");
            }
        }
        StringBuilder php = header(root);
        php.append(doc("", "The library this binding was generated for, and the runs a host makes of"
                + " it."));
        php.append("final class Binding extends \\Souther\\Runtime\\Binding\n{\n");
        php.append("    private const STATUSES = ").append(array(manifest.statuses())).append(";\n\n");
        php.append("    private const OUTCOMES = ").append(array(manifest.outcomes())).append(";\n");
        php.append("""

                    /**
                     * What makes a capability of each behavior, where something may require it, and
                     * the behaviors it requires, in order: what a run constructs what it calls from.
                     */
                    private const CONSTRUCTIONS = [
                %s    ];

                    /**
                     * Every behavior a host implements, as the library says, whether or not this binding
                     * adapts an implementation of it.
                     */
                    private const INJECTED = [%s];
                """.formatted(constructions, String.join(", ", injected)));
        php.append("""

                    /**
                     * Which manifest and declarations this binding was generated from, as their digest:
                     * a library that says another, or declarations that do, are refused.
                     */
                    private const SURFACE = '%s';

                    /**
                     * The library at `$library`, declared by the declarations the build wrote beside it,
                     * which were copied here, and by no others.
                     */
                    public static function load(string $library): self
                    {
                        return self::over(\\Souther\\Runtime\\NativeLibrary::load(
                            __DIR__ . '/%s', $library, self::SURFACE, self::STATUSES, self::OUTCOMES));
                    }

                    /**
                     * The library `opcache.preload` declared under `$scope`, for
                     * `ffi.enable=preload`: by what {@see preloadHeader()} answered, which is this
                     * binding's declarations and names the library, so the scope says which it is.
                     */
                    public static function preloaded(string $scope): self
                    {
                        return self::over(\\Souther\\Runtime\\NativeLibrary::preloaded(
                            $scope, self::SURFACE, self::STATUSES, self::OUTCOMES));
                    }

                    /**
                     * What a preload script hands `FFI::load()` for this library, under `$scope`, at
                     * `$library` on the machine it is deployed to.
                     */
                    public static function preloadHeader(string $scope, string $library): string
                    {
                        return \\Souther\\Runtime\\NativeLibrary::preloadHeader(
                            __DIR__ . '/%s', $scope, $library);
                    }

                    /** @var array<int, self> */
                    private static array $bindings = [];

                    /** @internal This binding, as it was loaded for `$library`. */
                    public static function in(\\Souther\\Runtime\\NativeLibrary $library): static
                    {
                        return self::$bindings[spl_object_id($library)]
                            ?? throw new \\LogicException('this binding was not loaded for that library');
                    }

                    /**
                     * @internal The session every function of this binding is called in: the
                     * innermost run going on this fiber of a library it was loaded for.
                     */
                    public static function session(): \\Souther\\Runtime\\Session
                    {
                        return self::innermostOf(self::$bindings);
                    }

                    /**
                     * One binding for each library, made the first time it is asked for: what each
                     * implementation is called through is made into a C entry here, and PHP keeps
                     * every entry it makes until the request ends, which a worker never does.
                     */
                    private static function over(\\Souther\\Runtime\\NativeLibrary $library): self
                    {
                        return self::$bindings[spl_object_id($library)] ??= new self($library, [
                %s        ], [
                %s        ], self::CONSTRUCTIONS, self::INJECTED);
                    }
                }
                """.formatted(surface.hex(), DECLARATIONS, DECLARATIONS, slots, functionSlots()));
        file(root, "Binding", php);
    }

    /**
     * What the library calls each closure PHP hands it as a function value through, one slot for
     * each function type as PHP holds it, as the members of a PHP array.
     */
    private String functionSlots() {
        StringBuilder slots = new StringBuilder();
        for (GivenFunction callable : hosting.values()) {
            slots.append("            '").append(callable.slot())
                    .append("' => new \\Souther\\Runtime\\FunctionSlot($library, '")
                    .append(Objects.requireNonNull(callable.crossing().make()).implementation().type())
                    .append("', '")
                    .append(Objects.requireNonNull(callable.crossing().make()).implement())
                    .append("',\n                ")
                    .append(adapting(List.copyOf(callable.takes()), callable.answers(),
                            "a function value of " + callable.phpDocType()))
                    .append("),\n");
        }
        return slots.toString();
    }

    /** A PHP array of {@code numbers}, in the order of the names so a build writes it the same. */
    private static String array(Map<String, Integer> numbers) {
        return new java.util.TreeMap<>(numbers).entrySet().stream()
                .map(it -> "'" + it.getKey() + "' => " + it.getValue())
                .collect(Collectors.joining(", ", "[", "]"));
    }

    /** A loader for the binding's classes, for a host that does not map the namespace itself. */
    private void autoload() throws IOException {
        String php = """
                <?php

                declare(strict_types=1);

                // Loads the classes of the binding generated under %s, from where they stand here.
                spl_autoload_register(static function (string $class): void {
                    $prefix = '%s\\\\';
                    if (strncmp($class, $prefix, strlen($prefix)) !== 0) {
                        return;
                    }
                    $file = __DIR__ . '/' . str_replace('\\\\', '/', substr($class, strlen($prefix))) . '.php';
                    if (is_file($file)) {
                        require $file;
                    }
                });
                """.formatted(root, quotedInSingle(root));
        Path at = into.resolve("autoload.php");
        Files.createDirectories(into);
        Files.writeString(at, php, StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------------------------------------
    // Writing.

    /**
     * What every class file of the binding begins with: its namespace. What follows is declared
     * only once the protocol held, which {@link #file} writes around it.
     */
    private static StringBuilder header(String namespace) {
        return opening(namespace);
    }

    private static StringBuilder opening(String namespace) {
        return new StringBuilder("<?php\n\n// Generated by souther-native-compiler from souther.json."
                + " Written again on every build.\n\ndeclare(strict_types=1);\n\nnamespace ")
                .append(namespace).append(";\n\n");
    }

    /** Where PSR-4 puts the classes of {@code namespace} under the root namespace. */
    private Path directoryOf(String namespace) {
        Path directory = into;
        if (!namespace.equals(root)) {
            for (String part : namespace.substring(root.length() + 1).split("\\\\")) {
                directory = directory.resolve(part);
            }
        }
        return directory;
    }

    /**
     * A {@code @param} line of a docblock for {@code crossing} under {@code name}, where the
     * docblock says more of it than its PHP type does, and nothing where it does not.
     */
    private static String paramLine(Crossing crossing, String name) {
        return crossing.phpDocType().equals(crossing.phpType()) ? ""
                : "     * @param " + crossing.phpDocType() + " $" + name + "\n";
    }

    /**
     * A member's docblock: {@code text}, then each of {@code params}, then {@code @return} where
     * what it answers is more than its PHP type says.
     */
    private static String docLines(List<String> text, List<String> params, Crossing answers) {
        List<String> lines = new ArrayList<>(text);
        List<String> tags = new ArrayList<>(params);
        if (!answers.phpDocType().equals(answers.phpType())) {
            tags.add("@return " + answers.phpDocType());
        }
        if (tags.isEmpty() && lines.size() == 1) {
            return "    /** " + lines.getFirst() + " */\n";
        }
        if (!tags.isEmpty()) {
            lines.add("");
            lines.addAll(tags);
        }
        return lines.stream().map(it -> it.isEmpty() ? "     *" : "     * " + it)
                .collect(Collectors.joining("\n", "    /**\n", "\n     */\n"));
    }

    private static String doc(String indent, String text) {
        return indent + "/**\n" + indent + " * " + text + "\n" + indent + " */\n";
    }

    private static String quotedInSingle(String text) {
        return text.replace("\\", "\\\\").replace("'", "\\'");
    }

    /**
     * Writes {@code php} where PSR-4 puts {@code namespace\name} under the root namespace, with
     * everything after its {@link #header} declared under the condition that the runtime speaks the
     * protocol this binding was generated for ({@link #RUNTIME_PROTOCOL}), and refused otherwise.
     *
     * <p>Every class and interface of the binding is declared here, so none is declared before the
     * runtime is held to the protocol, whatever kind it is. PHP declares a class at the top of a file
     * when the file is compiled, before any statement in it runs, where it has no parent or its
     * parent is declared already; a check that threw would then leave the class declared, and the
     * next reach of it would not autoload, so never check again. A declaration inside a condition is
     * made when the condition is reached, and is not made where it does not hold.
     *
     * <p>Each file compares the runtime's {@code Binding::PROTOCOL}, the one name of the runtime
     * that is the same in every protocol, with the number it was generated for, itself: one path to
     * a declaration and one proposition on it, whatever else stands beside the file, a file of
     * another generation of the binding among it. Nothing is kept between files, and nothing is
     * read from another file: comparing a class constant costs a file about what reading a
     * constant a first check defined did (200 class files load in 4.5 ms either way, warm opcache).
     */
    private void file(String namespace, String name, CharSequence php) throws IOException {
        String opening = opening(namespace).toString();
        if (!php.toString().startsWith(opening)) {
            throw new IllegalStateException(namespace + "\\" + name + " is not begun by header()");
        }
        String speaks = "(\\defined('\\Souther\\Runtime\\Binding::PROTOCOL')"
                + " ? \\Souther\\Runtime\\Binding::PROTOCOL : 0)";
        String declared = opening + "if (" + speaks + " === " + RUNTIME_PROTOCOL + ") {\n\n"
                + php.subSequence(opening.length(), php.length())
                + "} else {\n    throw new \\LogicException('this binding was generated for version "
                + RUNTIME_PROTOCOL + " of what it calls of souther-lang/php-runtime, and the runtime"
                + " installed is version ' . " + speaks + ");\n}\n";
        Path directory = directoryOf(namespace);
        Files.createDirectories(directory);
        Path at = directory.resolve(name + ".php");
        Files.writeString(at, declared, StandardCharsets.UTF_8);
    }
}
