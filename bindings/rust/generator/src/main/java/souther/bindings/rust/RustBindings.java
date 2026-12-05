package souther.bindings.rust;

import org.jspecify.annotations.Nullable;
import souther.bindings.Claimed;
import souther.bindings.BindingInput;
import souther.bindings.SurfaceFingerprint;
import souther.bindings.Manifest;
import souther.bindings.Manifest.Case;
import souther.bindings.Manifest.Declaration;
import souther.bindings.Manifest.Function;
import souther.bindings.Manifest.Parameter;
import souther.bindings.Manifest.Type;
import souther.bindings.Manifest.Word;
import souther.bindings.NotBindable;
import souther.bindings.ValueCrossing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Writes the Rust crate a host calls a library through, from the manifest the build wrote beside
 * it.
 *
 * <p>Reads the manifest and nothing else, as the PHP generator does. What it writes is the
 * manifest's surface as Rust: a module for each module of the model, a handle for each published
 * type and a function for each behavior a host can call, over the runtime crate in
 * {@code bindings/rust/runtime}, which is where a run's lifetime, loading the library and what each
 * status means are kept. The functions are looked up by name through the library a host loads by
 * path, into a table of typed function pointers this writes from the manifest ({@code ffi.rs}); no
 * header is read and nothing is linked.
 *
 * <p>What a host has no way to reach is not written: a behavior the manifest says is unavailable, a
 * field with no {@code read}, a type Rust has no representation for here. How a value crosses is
 * read off the manifest's shape for it, and what is decided here is only how Rust holds it
 * ({@link Crossing}).
 */
public final class RustBindings {

    /** What says a directory is a Rust binding this wrote, and may be replaced whole. */

    /** The version of the runtime crate what this writes calls; held to the crate's by a test. */
    static final String RUNTIME_VERSION = "0.3";

    /**
     * The oldest Rust a crate this writes builds with, which is the runtime crate's, since it depends
     * on that crate and on Raoh, which asks for no newer; held to the crate's by a test.
     */
    static final String RUST_VERSION = "1.88";

    /**
     * Every name the root of the crate declares, which no top module of the model may be. A test
     * holds every crate it generates to this: a name its {@code lib.rs} declares and this leaves
     * out fails there, before a model named so fails in rustc.
     */
    static final List<String> ROOT = List.of("Library", "Run", "Scope", "Decoding", "AlreadyRunning",
            "Construction", "Date", "DateTime", "Decimal", "Failure", "HostError", "Instant",
            "LoadError", "NotADecimal", "NotATemporal", "NotRun", "Reading", "Row", "RowIdentity",
            "RowKind", "RowOutcome", "Time", "raoh", "__ffi");

    private final Manifest manifest;
    private final SurfaceFingerprint surface;
    private final String crate;
    private final Path into;

    /** What each declared type is, by {@code module.Name}. */
    private final Map<String, Declared> declared = new LinkedHashMap<>();

    /** Each module, by its name. */
    private final Map<String, Manifest.Module> modules = new LinkedHashMap<>();

    /** Each Rust module the crate has, by its path, and what is written in it. */
    private final Map<List<String>, RustModule> tree = new LinkedHashMap<>();

    /** The type each behavior is written as, by {@code module.name}, where it has one. */
    private final Map<String, BehaviorType> behaviorTypes = new LinkedHashMap<>();

    /** The type of every function the generated code calls, by its symbol, in the order first asked for. */
    private final Map<String, String> symbols = new LinkedHashMap<>();

    private RustBindings(Manifest manifest, SurfaceFingerprint surface, String crate, Path into) {
        this.manifest = manifest;
        this.surface = surface;
        this.crate = crate;
        this.into = into;
    }

    /**
     * Refuses what a generation as {@code crate} would refuse whatever the manifest said: a name
     * Cargo will not take.
     *
     * @throws NotBindable where the name would be refused
     */
    public static void refuseAhead(String crate) {
        RustNames.crateName(crate);
    }

    /**
     * Writes the binding of what the input's manifest describes into {@code into}, as the crate
     * {@code crate}, which a host depends on by path; and answers {@code into}.
     *
     * @throws NotBindable where a name in the model is not one Rust takes
     */
    public static Path generate(BindingInput input, Path into, String crate) throws IOException {
        String name = RustNames.crateName(crate);
        Files.createDirectories(into);
        new RustBindings(input.manifest(), input.fingerprint(), name, into).write();
        return into;
    }

    /** A declared type, and where the crate writes it. */
    private record Declared(String module, Declaration declaration, List<String> path, String name) {

        /** The type as a path from the root of the crate, without its lifetime. */
        String type() {
            return "crate::" + String.join("::", path) + "::" + name;
        }

        String key() {
            return module + "." + declaration.name();
        }
    }

    /** One module of the crate: its children, and the Rust written in it. */
    private static final class RustModule {
        final Set<String> children = new LinkedHashSet<>();
        final StringBuilder items = new StringBuilder();
        /**
         * The types this generator names itself, each written the first time something written
         * holds a value of it: kept apart from the items, which may be halfway through one then.
         */
        final StringBuilder named = new StringBuilder();
        final Claimed types;
        final Claimed values;

        RustModule(String where) {
            types = new Claimed("the types of " + where);
            values = new Claimed("the functions of " + where);
            types.claim("rt", "the runtime crate's alias");
        }
    }

    private RustModule moduleAt(List<String> path) {
        RustModule module = tree.get(path);
        if (module != null) {
            return module;
        }
        module = new RustModule(path.isEmpty() ? "the crate's root" : "module `"
                + String.join("::", path) + "`");
        tree.put(path, module);
        if (!path.isEmpty()) {
            List<String> parent = path.subList(0, path.size() - 1);
            RustModule above = moduleAt(parent);
            String child = path.getLast();
            if (above.children.add(child)) {
                above.types.claim(child, "module `" + String.join("::", path) + "`");
            }
        }
        return module;
    }

    private void write() throws IOException {
        RustModule root = moduleAt(List.of());
        ROOT.forEach(it -> root.types.claim(it, "the generated `" + it + "`"));
        for (Manifest.Module module : manifest.modules()) {
            List<String> path = RustNames.modulePath(module.name());
            RustModule at = moduleAt(path);
            modules.put(module.name(), module);
            for (Declaration declaration : module.declarations()) {
                String what = "type `" + module.name() + "." + declaration.name() + "`";
                String name = at.types.claim(RustNames.identifier(declaration.name(), what), what);
                Declared it = new Declared(module.name(), declaration, path, name);
                declared.put(it.key(), it);
                if (declaration instanceof Declaration.Sum) {
                    at.types.claim(name + "Case", "the cases of " + what);
                }
            }
        }
        behaviorTypes();
        for (Manifest.Module module : manifest.modules()) {
            module(module);
        }
        typesThatOnlyAdd();
        library();
        ffi();
        for (Map.Entry<List<String>, RustModule> it : tree.entrySet()) {
            if (!it.getKey().isEmpty()) {
                moduleFile(it.getKey(), it.getValue());
            }
        }
        cargo();
    }

    // ---------------------------------------------------------------------------------------------
    // What a model type crosses as.

    /** How Rust holds {@code value}, crossing the way {@code way} says, or null where it has no way. */
    private @Nullable Crossing held(Manifest.Module module, ValueCrossing value, Manifest.Way way) {
        Crossing made = switch (value) {
            case ValueCrossing.Primitive it -> Crossing.Whole.primitive(it.type().primitive(), it.word());
            case ValueCrossing.Handle it -> it.word() == Word.VALUE
                    ? handle(it.type().module(), it.type().name()) : null;
            // Handed to Rust only as a behavior's answer, which says which case it is
            // (`answered`): anywhere else Rust would be handed a value of it told nothing.
            case ValueCrossing.Union it -> it.word() == Word.VALUE && way == Manifest.Way.GIVEN
                    ? oneOf(module, it.type(), null) : null;
            case ValueCrossing.Optional it -> held(module, it.of(), way) instanceof Crossing of
                    ? new Crossing.Optional(of) : null;
            case ValueCrossing.Tuple it -> {
                List<Crossing> members = helds(module, it.members(), way);
                yield members == null ? null : new Crossing.Tuple(members);
            }
            case ValueCrossing.Listed it -> {
                if (!it.crosses(way) || !(held(module, it.element(), way) instanceof Crossing element)) {
                    yield null;
                }
                Manifest.ListCrossing listed = it.crossing();
                Manifest.ListRead read = listed.read();
                yield new Crossing.Listed(element, listed,
                        listed.construct() == null ? null : symbol(listed.construct()),
                        read == null ? null : symbol(read.length()),
                        read == null ? null : symbol(read.at()));
            }
            case ValueCrossing.FunctionValue it -> {
                FunctionEnum function = functionEnum(module, it);
                // Handed to Rust, a function value is one the library made, which is called through
                // the library; handed over, it may be one of the host's, which the library calls.
                yield function == null
                        || !(way == Manifest.Way.HANDED ? function.called() : function.hosted())
                        ? null : new Crossing.Function(function.type(), it.shape(),
                                function.written());
            }
        };
        if (made != null && !made.shape().equals(value.shape())) {
            throw new IllegalStateException("this binding holds a value crossing as " + value.shape()
                    + " as what crosses as " + made.shape());
        }
        return made;
    }

    /**
     * Writes each type the generator names for what {@code takes} and {@code answers} hold that is
     * not written yet. Whatever writes a function of them asks this first, and nothing that only
     * asks whether they can be held does: so the name of such a type is claimed where a host
     * reaches something through it, and nowhere else.
     *
     * @throws NotBindable where such a type cannot be named
     */
    private static void written(List<Crossing> takes, Crossing answers) {
        takes.forEach(Crossing::write);
        answers.write();
    }

    /** How Rust holds each of {@code values}, or null where it has no way to hold any of them. */
    private @Nullable List<Crossing> helds(Manifest.Module module, List<ValueCrossing> values,
                                           Manifest.Way way) {
        List<Crossing> made = new ArrayList<>();
        for (ValueCrossing value : values) {
            Crossing it = held(module, value, way);
            if (it == null) {
                return null;
            }
            made.add(it);
        }
        return made;
    }

    /**
     * How the library hands Rust what {@code behavior} answers, or null where it has no way to: a
     * union no declaration names as the variant of the member the case the library says it is
     * belongs to, and anything else as a value of its type is handed.
     */
    private @Nullable Crossing answered(Manifest.Module module, Manifest.Answer answer,
                                        ValueCrossing value) {
        if (!(answer.type() instanceof Type.Union union)) {
            return held(module, value, Manifest.Way.HANDED);
        }
        Manifest.UnionAnswer told = Objects.requireNonNull(answer.union());
        if (!(value instanceof ValueCrossing.Union it) || it.word() != Word.VALUE || told.which() == null) {
            return null;
        }
        return oneOf(module, union, told);
    }

    /**
     * The enum each union no declaration names is written as, by the module that says it and its
     * members, once it is asked for. A union belongs to the module that says it, and two modules
     * that say one alike each have their own enum: whose it is, and so whose names it is held to,
     * is then nothing that the order the modules are asked in decides.
     */
    private final Map<List<Object>, UnionEnum> unions = new LinkedHashMap<>();

    /** A union's enum: where it stands, and its members. */
    private record UnionEnum(String type, List<Crossing.OneOf.Member> members, Written written) {
    }

    /**
     * {@code union} as the enum generated for it in {@code module}'s module, written where
     * something written holds a value of it, and told its case as {@code told} says where it is
     * handed to Rust. Null where a member has no way to be held: a declared type with no handle, a
     * primitive Rust holds no way, a case the language gives. What the enum and its variants would
     * be called is no reason for null: a name that cannot be written refuses the binding where the
     * enum is written.
     */
    private Crossing.@Nullable OneOf oneOf(Manifest.Module module, Type.Union union,
                                           Manifest.@Nullable UnionAnswer told) {
        UnionEnum made = unions.computeIfAbsent(List.of(module.name(), union.cases()),
                key -> unionEnum(module, union));
        if (made == null) {
            return null;
        }
        if (told == null) {
            return new Crossing.OneOf(made.type(), made.members(), null, made.written());
        }
        List<Crossing.OneOf.Arm> arms = new ArrayList<>();
        for (Case of : told.cases()) {
            Crossing.OneOf.Arm arm = arm(union, made, of);
            if (arm == null) {
                return null;
            }
            arms.add(arm);
        }
        return new Crossing.OneOf(made.type(), made.members(),
                new Crossing.OneOf.Told(symbol(Objects.requireNonNull(told.which())), arms),
                made.written());
    }

    /**
     * How a value the library says is the case {@code of} is made, as the member of {@code union}
     * it is or the member sum it is a case of; null where it is neither, a case the model keeps.
     */
    private Crossing.OneOf.@Nullable Arm arm(Type.Union union, UnionEnum made, Case of) {
        for (int at = 0; at < union.cases().size(); at++) {
            Crossing.OneOf.Member member = made.members().get(at);
            Case each = union.cases().get(at);
            if (each.equals(of)) {
                return new Crossing.OneOf.Arm(member, member.read() == null
                        ? member.whole().of(List.of("value"))
                        : carried(member.read(), member.whole()));
            }
        }
        if (of instanceof Case.Declared leaf) {
            for (int at = 0; at < union.cases().size(); at++) {
                if (union.cases().get(at) instanceof Case.Declared d
                        && declared.get(d.module() + "." + d.name()) instanceof Declared it
                        && it.declaration() instanceof Declaration.Sum sum
                        && cases(sum).contains(leaf.module() + "." + leaf.name())) {
                    Crossing.OneOf.Member member = made.members().get(at);
                    return new Crossing.OneOf.Arm(member, member.whole().of(List.of("value")));
                }
            }
        }
        return null;
    }

    /**
     * {@code type} as a model writes it, each declared type with its module: what a name this
     * generator makes up is said to be of, since two types can come to one such name.
     */
    private static String spelt(Type type) {
        return switch (type) {
            case Type.Primitive it -> it.primitive().spelt();
            case Type.Declared it -> it.module() + "." + it.name();
            case Type.Union it -> it.cases().stream().map(each -> switch (each) {
                case Case.Declared d -> d.module() + "." + d.name();
                case Case.Primitive p -> p.primitive().spelt();
                case Case.Language l -> l.name();
            }).collect(Collectors.joining(" | "));
            case Type.Option it -> spelt(it.of()) + "?";
            case Type.Tuple it -> spelt(it.of());
            case Type.Function it -> spelt(it.takes()) + " -> " + spelt(it.answers());
            case Type.ListOf it -> "List<" + spelt(it.of()) + ">";
            case Type.SetOf it -> "Set<" + spelt(it.of()) + ">";
            case Type.MapOf it -> "Map<" + spelt(it.key()) + ", " + spelt(it.value()) + ">";
            case Type.Never it -> "Never";
            case Type.Nothing it -> "Nothing";
        };
    }

    private static String spelt(List<Type> types) {
        return "(" + types.stream().map(RustBindings::spelt).collect(Collectors.joining(", ")) + ")";
    }

    private @Nullable UnionEnum unionEnum(Manifest.Module module, Type.Union union) {
        List<Crossing.OneOf.Member> members = new ArrayList<>();
        Set<String> variants = new java.util.HashSet<>();
        List<String> twice = new ArrayList<>();
        for (Case each : union.cases()) {
            Crossing.OneOf.Member member = switch (each) {
                case Case.Declared d -> {
                    Declared it = declared.get(d.module() + "." + d.name());
                    yield it == null ? null
                            : new Crossing.OneOf.Member(it.name(), Crossing.Whole.handle(it.type()),
                            null, null);
                }
                case Case.Primitive p -> {
                    Manifest.CaseCrossing crossing = manifest.crossing(p);
                    Word held = crossing.holds();
                    Crossing.Whole whole = held == null ? null
                            : Crossing.Whole.primitive(p.primitive(), held);
                    yield whole == null ? null : new Crossing.OneOf.Member(p.primitive().spelt(), whole,
                            symbol(crossing.make()), symbol(Objects.requireNonNull(crossing.read())));
                }
                case Case.Language l -> null;
            };
            if (member == null) {
                return null;
            }
            if (!variants.add(member.variant())) {
                twice.add(member.variant());
            }
            members.add(member);
        }
        String name = members.stream().map(Crossing.OneOf.Member::variant)
                .collect(Collectors.joining("Or"));
        List<String> path = RustNames.modulePath(module.name());
        RustModule at = moduleAt(path);
        boolean holds = members.stream().anyMatch(it -> it.whole().kind() == Crossing.Whole.Kind.HANDLE);
        String lifetime = holds ? "<'run>" : "";
        String what = spelt(union);
        return new UnionEnum("crate::" + String.join("::", path) + "::" + name + lifetime, members,
                new Written(() -> {
                    String of = "the enum of the union `" + what + "`";
                    if (!twice.isEmpty()) {
                        throw new NotBindable(of + " would have two variants called `"
                                + twice.getFirst() + "`");
                    }
                    if (!RustNames.takes(name)) {
                        throw new NotBindable(of + " would be `" + name
                                + "`, which Rust takes for no type's name");
                    }
                    at.types.claim(name, of);
                    at.named.append("""

                            /// A value of `%s`: one of its members.
                            #[derive(Clone)]
                            pub enum %s%s {
                            %s}
                            """.formatted(what, name, lifetime, members.stream()
                            .map(it -> "    " + it.variant() + "(" + it.whole().owned() + "),\n")
                            .collect(Collectors.joining())));
                }));
    }

    /**
     * The enum a function type is written as: where it stands, and whether a value the library made
     * can be called ({@code called}) and a host's own function handed over ({@code hosted}).
     */
    private record FunctionEnum(String type, boolean called, boolean hosted, Written written) {
    }

    /**
     * Each function type's enum, by the module that says it, the type and the shape it crosses in,
     * once it is asked for: a function type belongs to the module that says it, as a union does.
     */
    private final Map<List<Object>, FunctionEnum> functions = new LinkedHashMap<>();

    /**
     * {@code type} crossing as {@code shape} as the enum generated for it, written in {@code module}'s
     * module where something written holds a value of it; or null where a value of it can be
     * neither called nor made: what it takes or answers has no way to cross either way it would.
     * Its name is no reason for null: one Rust will not take, or another type of the module
     * already is, refuses the binding where the enum is written.
     *
     * <p>Calling one the library made hands over what it takes and is handed what it answers;
     * a host's own is handed what it takes and hands back what it answers. The two are asked
     * apart, since a union is handed over and not handed to Rust, and each is written where the
     * manifest says how ({@code call}, {@code make}).
     */
    private @Nullable FunctionEnum functionEnum(Manifest.Module module,
                                                ValueCrossing.FunctionValue value) {
        List<Object> key = List.of(module.name(), value.type(), value.shape());
        if (functions.containsKey(key)) {
            return functions.get(key);
        }
        functions.put(key, null);
        Manifest.FunctionCrossing crossing = value.crossing();
        List<Crossing> handedOver = crossing.call() == null ? null
                : helds(module, value.takes(), Manifest.Way.GIVEN);
        Crossing answered = crossing.call() == null ? null
                : held(module, value.answers(), Manifest.Way.HANDED);
        boolean called = handedOver != null && answered != null;
        List<Crossing> handed = crossing.make() == null ? null
                : helds(module, value.takes(), Manifest.Way.HANDED);
        Crossing answering = crossing.make() == null ? null
                : held(module, value.answers(), Manifest.Way.GIVEN);
        boolean hosted = handed != null && answering != null;
        if (!called && !hosted) {
            return null;
        }
        List<Crossing> takes = called ? handedOver : handed;
        Crossing answers = called ? answered : answering;
        String name = "Fn" + takes.stream().map(Crossing::label).collect(Collectors.joining("And"))
                + "To" + answers.label();
        List<String> path = RustNames.modulePath(module.name());
        FunctionEnum made = new FunctionEnum(
                "crate::" + String.join("::", path) + "::" + name + "<'run>", called, hosted,
                new Written(() -> write(module, value, name, called, hosted, takes, answers,
                        handed, answering)));
        functions.put(key, made);
        return made;
    }

    /**
     * Writes the enum of the function type {@code value}, {@code name}, in {@code module}'s
     * module, with the types generated for what it takes and answers.
     *
     * @throws NotBindable where a name written for it is one Rust will not take or another type
     *                     of the module already is
     */
    private void write(Manifest.Module module, ValueCrossing.FunctionValue value, String name,
                       boolean called, boolean hosted, List<Crossing> takes, Crossing answers,
                       @Nullable List<Crossing> handed, @Nullable Crossing answering) {
        RustModule at = moduleAt(RustNames.modulePath(module.name()));
        Manifest.FunctionCrossing crossing = value.crossing();
        written(takes, answers);
        String of = "the function type `" + spelt(value.type()) + "`";
        if (!RustNames.takes(name)) {
            throw new NotBindable("the enum of " + of + " would be `" + name
                    + "`, which Rust takes for no type's name");
        }
        at.types.claim(name, "the enum of " + of);
        at.types.claim(name + "Kind", "the private enum of " + of);
        // Where a value the library made is called, these are what is handed over and answered.
        List<Crossing> handedOver = takes;
        Crossing answered = answers;
        int before = at.named.length();

        List<String> inputs = java.util.stream.IntStream.range(0, takes.size())
                .mapToObj(it -> "input" + it).toList();
        String host = name + "Host";
        String kind = name + "Kind";
        at.types.claim(host, "the type of a host's function of " + of);
        String signed = "dyn for<'x> Fn(&mut crate::Run<'x>" + takes.stream()
                .map(it -> ", " + it.owned().replace("'run", "'x")).collect(Collectors.joining())
                + ") -> Result<" + answers.owned().replace("'run", "'x") + ", crate::HostError>";
        String parameters = java.util.stream.IntStream.range(0, takes.size())
                .mapToObj(it -> ", " + inputs.get(it) + ": " + takes.get(it).owned())
                .collect(Collectors.joining());
        String what = "a function value of " + String.join(", ", takes.stream()
                .map(Crossing::owned).toList()) + " to " + answers.owned();

        StringBuilder callArm = new StringBuilder();
        if (called) {
            callArm.append("            " + kind + "::Library(held) => {\n")
                    .append("                let function = held.word_in(run)?;\n")
                    .append("                let library = run.library();\n");
            List<String> given = new ArrayList<>(List.of("function"));
            int word = 0;
            for (int place = 0; place < takes.size(); place++) {
                String input = inputs.get(place);
                callArm.append("                let ").append(input).append(" = &").append(input)
                        .append(";\n")
                        .append("                let view").append(place).append(" = ")
                        .append(handedOver.get(place).viewOf(input)).append(";\n");
                for (String expression : handedOver.get(place).given("view" + place)) {
                    String local = "given" + word++;
                    callArm.append("                let ").append(local).append(" = ")
                            .append(expression).append(";\n");
                    given.add(local);
                }
            }
            List<String> rooms = rooms(callArm, "                ", answered.words());
            rooms.forEach(room -> given.add("&mut " + room));
            callArm.append("                run.call(|| unsafe { (library.symbols.")
                    .append(symbol(Objects.requireNonNull(crossing.call()))).append(")(")
                    .append(String.join(", ", given)).append(") })?;\n")
                    .append("                Ok(").append(answered.of(rooms)).append(")\n")
                    .append("            }\n");
        } else {
            callArm.append("            " + kind + "::Library(_) => unreachable!(\"the library hands over no ")
                    .append(what).append(" it offers no way to call\"),\n");
        }

        StringBuilder wordArm = new StringBuilder();
        StringBuilder entry = new StringBuilder();
        String dispatch = "__" + name + "Hosted";
        String function = "__" + name + "_hosted";
        if (hosted) {
            Manifest.FunctionMaking making = Objects.requireNonNull(crossing.make());
            symbols.putIfAbsent(making.implement(), "rt::FunctionImplementFn");
            wordArm.append("""
                            @KIND@::Host(function) => {
                                let library = run.library();
                                let key = std::rc::Rc::as_ptr(function).cast::<()>() as usize;
                                let hosted = %s { library, function: function.clone() };
                                // SAFETY: the function is the library's making a value of this shape,
                                // and the entry below is of the type it calls, reading the dispatch.
                                Ok(unsafe {
                                    run.host_function(library.symbols.%s, %s as *const std::ffi::c_void, key, hosted)
                                })
                            }
                    """.formatted(dispatch, making.implement(), function));
            List<String> cParameters = new ArrayList<>();
            List<String> handedWords = new ArrayList<>();
            List<String> roomWords = new ArrayList<>();
            for (Parameter parameter : making.implementation().takes()) {
                if (parameter.word() == Word.USERDATA && cParameters.isEmpty()) {
                    cParameters.add("userdata: *mut std::ffi::c_void");
                } else if (parameter.mode() == Parameter.Mode.GIVEN) {
                    String n = "handed" + handedWords.size();
                    handedWords.add(n);
                    cParameters.add(n + ": " + Crossing.word(parameter.word()));
                } else {
                    String n = "answer" + roomWords.size();
                    roomWords.add(n);
                    cParameters.add(n + ": *mut " + Crossing.word(parameter.word()));
                }
            }
            StringBuilder made2 = new StringBuilder();
            int word = 0;
            for (int place = 0; place < handed.size(); place++) {
                int wide = handed.get(place).words().size();
                made2.append("        let ").append(inputs.get(place)).append(" = ")
                        .append(handed.get(place).of(handedWords.subList(word, word + wide)))
                        .append(";\n");
                word += wide;
            }
            entry.append("""

                    #[doc(hidden)]
                    pub struct %s {
                        library: *const crate::Library,
                        function: std::rc::Rc<%s>,
                    }

                    unsafe extern "C" fn %s(%s) -> u32 {
                        // SAFETY: what the library hands first is what the value was made with, kept by
                        // the run it was made in for as long as the value may be called, and so is the
                        // library it points at.
                        let hosted = unsafe { &*userdata.cast::<%s>() };
                        let library = unsafe { &*hosted.library };
                        rt::implemented(library, |run| {
                            let run: &mut crate::Run<'_> = run;
                    %s        let answer = (hosted.function)(run%s)
                                .map_err(|error| Box::new(rt::CallbackFailure::Host(error)) as rt::HostError)?;
                    %s        Ok(())
                        })
                    }
                    """.formatted(dispatch, host, function, String.join(", ", cParameters),
                    dispatch, made2, inputs.stream().map(it -> ", " + it)
                            .collect(Collectors.joining()),
                    answer(answering, roomWords, "        ")));
        } else {
            wordArm.append("            " + kind + "::Host(_) => panic!(\"the library offers no way to make ")
                    .append(what).append(" of a host's own function\"),\n");
        }

        at.named.append("""

                /// A function of the host's own that is %s.
                pub type %s = %s;

                /// %s: one the library made, or a function of the host's own.
                ///
                /// What the library made is held as the value it answered and nothing here says
                /// which function type it is of but this type, so it is made only by the library and
                /// never by a caller: a value of another function type could not be put in one.
                #[derive(Clone)]
                pub struct %s<'run>(@KIND@<'run>);

                #[derive(Clone)]
                enum @KIND@<'run> {
                    /// One the library made, called through the library.
                    Library(rt::Held<'run, crate::Library>),
                    /// A function of the host's own, which the library calls in the run of the call
                    /// reaching it. Kept by the run it is handed over in until that run ends.
                    Host(std::rc::Rc<%s>),
                }

                impl<'run> %s<'run> {
                    /// A function of the host's own.
                    pub fn host(function: impl for<'x> Fn(&mut crate::Run<'x>%s) -> Result<%s, crate::HostError> + 'static) -> Self {
                        %s(@KIND@::Host(std::rc::Rc::new(function)))
                    }

                    /// Calls it in `run`, with what it takes.
                    ///
                    /// # Errors
                    ///
                    /// What the call comes to where it answers no value; [`crate::Failure::Foreign`]
                    /// where another library made it.
                    pub fn call(&self, run: &mut crate::Run<'run>%s) -> Result<%s, crate::Failure> {
                        match &self.0 {
                            @KIND@::Host(function) => function(run%s).map_err(crate::Failure::Host),
                %s        }
                    }

                    /// The function value the library answered at `at`.
                    ///
                    /// # Safety
                    ///
                    /// `at` is a function value of this type `library` answered that is good for
                    /// `'run`.
                    #[doc(hidden)]
                    pub unsafe fn __held(library: &'run crate::Library, at: rt::Word) -> Self {
                        // SAFETY: what the caller says.
                        %s(@KIND@::Library(unsafe { rt::Held::new(library, at) }))
                    }

                    /// The value, as the library of `run` is handed it: one another library made is
                    /// refused, and a host's function is made into one there the first time it is
                    /// handed over.
                    #[doc(hidden)]
                    pub fn __word(&self, run: &mut crate::Run<'_>) -> Result<rt::Word, crate::Failure> {
                        match &self.0 {
                            @KIND@::Library(held) => held.word_in(run),
                %s        }
                    }
                }
                %s""".formatted(what, host, signed,
                what.substring(0, 1).toUpperCase() + what.substring(1), name, host,
                name, takes.stream().map(it -> ", " + it.owned().replace("'run", "'x"))
                        .collect(Collectors.joining()), answers.owned().replace("'run", "'x"), name,
                parameters, answers.owned(), inputs.stream().map(it -> ", " + it)
                        .collect(Collectors.joining()), callArm, name, wordArm, entry));
        // The one name the private enum has, filled into everything written above.
        at.named.replace(before, at.named.length(),
                at.named.substring(before).replace("@KIND@", kind));
    }

    /**
     * What an implementation's entry writes once the host answered {@code answer}: its view, the
     * words of it, and each written through the room the library handed over, in order.
     */
    private static String answer(Crossing answers, List<String> rooms, String indent) {
        // Handed to rt::crossing rather than declared and called where it stands (clippy's
        // redundant_closure_call refuses a bare `(|| { ... })()`): a String, Date, Time, DateTime,
        // Instant or declared-type handle among what is answered can fail crossing back into the
        // library (souther-native-compiler#109's REQUIRED_FORM_HAS_NO_PLACE among them), and
        // rt::crossing boxes that as rt::CallbackFailure::Crossing so `answered` can tell it apart
        // from rt::CallbackFailure::Host, the host implementation's own error boxed the same way
        // just above this in the surrounding template: a host may legitimately answer a `Failure`
        // as its own error, so which happened cannot be told apart by the payload's type alone.
        StringBuilder body = new StringBuilder();
        body.append(indent).append("    let answer = &answer;\n");
        String view = Crossing.let("answer", answers.viewOf("answer"));
        if (!view.isEmpty()) {
            body.append(indent).append("    ").append(view).append("\n");
        }
        List<String> given = answers.given("answer");
        for (int place = 0; place < given.size(); place++) {
            body.append(indent).append("    let given").append(place).append(" = ")
                    .append(given.get(place)).append(";\n");
        }
        for (int place = 0; place < given.size(); place++) {
            body.append(indent)
                    .append("    // SAFETY: the room is the library's, handed over for this.\n")
                    .append(indent).append("    unsafe { *").append(rooms.get(place))
                    .append(" = given").append(place).append(" };\n");
        }
        body.append(indent).append("    Ok(())\n");
        return indent + "rt::crossing(|| {\n" + body + indent + "})?;\n";
    }

    /** The handle of the declared type {@code module.name}, or null where it has none. */
    private Crossing.@Nullable Whole handle(String module, String name) {
        Declared it = declared.get(module + "." + name);
        return it == null ? null : Crossing.Whole.handle(it.type());
    }

    /** The field of the symbol table {@code function} is called through, noted to be looked up. */
    private String symbol(Function function) {
        String type = functionType(function.takes(), function.answers());
        String before = symbols.putIfAbsent(function.name(), type);
        if (before != null && !before.equals(type)) {
            throw new IllegalArgumentException("the manifest says " + function.name()
                    + " is both " + before + " and " + type);
        }
        return function.name();
    }

    /** The type of a pointer to a C function taking {@code takes} and answering {@code answers}. */
    private static String functionType(List<Parameter> takes, @Nullable Word answers) {
        String parameters = takes.stream().map(it -> switch (it.mode()) {
            case GIVEN -> Crossing.word(it.word());
            case ROOM -> "*mut " + Crossing.word(it.word());
            case SLICE -> "*const " + Crossing.word(it.word());
        }).collect(Collectors.joining(", "));
        return "unsafe extern \"C\" fn(" + parameters + ")"
                + (answers == null ? "" : " -> " + Crossing.word(answers));
    }

    // ---------------------------------------------------------------------------------------------
    // A module.

    private void module(Manifest.Module module) {
        RustModule at = moduleAt(RustNames.modulePath(module.name()));
        for (Declaration declaration : module.declarations()) {
            Declared it = declared.get(module.name() + "." + declaration.name());
            switch (declaration) {
                case Declaration.Sum sum -> sum(at, module, it, sum);
                default -> handleType(at, module, it);
            }
        }
        behaviors(at, module);
        values(at, module);
        for (Manifest.Injection injection : module.injections()) {
            BehaviorType it = behaviorTypes.get(module.name() + "." + injection.name());
            if (it != null) {
                injected(at, module, injection, it);
            }
        }
        for (Manifest.Behavior behavior : module.behaviors()) {
            BehaviorType it = behaviorTypes.get(module.name() + "." + behavior.name());
            if (it != null) {
                bound(at, module, behavior, it);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // A handle: what every declared type is held as.

    /** The struct a value of {@code it} is held as, and what reads and writes it. */
    private void handleStruct(RustModule at, Declared it, String doc, Claimed methods) {
        for (String fixed : List.of("__word", "__held")) {
            methods.claim(fixed, "the generated `" + fixed + "`");
        }
        at.items.append("""

                /// %s
                #[derive(Clone, Copy)]
                pub struct %s<'run> {
                    pub(crate) held: rt::Held<'run, crate::Library>,
                }

                impl<'run> %s<'run> {
                    /// The value at `at`, which `library` answered.
                    ///
                    /// # Safety
                    ///
                    /// `at` is a value of this type `library` answered that is good for `'run`.
                    #[doc(hidden)]
                    pub unsafe fn __held(library: &'run crate::Library, at: rt::Word) -> Self {
                        // SAFETY: what the caller says.
                        %s { held: unsafe { rt::Held::new(library, at) } }
                    }

                    /// Where the value stands, as a computation started in `run` is handed it: one
                    /// another library made is refused.
                    ///
                    /// # Errors
                    ///
                    /// [`crate::Failure::Foreign`] where another library made it.
                    #[doc(hidden)]
                    pub fn __word(self, run: &crate::Run<'_>) -> Result<rt::Word, crate::Failure> {
                        self.held.word_in(run)
                    }
                """.formatted(doc, it.name(), it.name(), it.name()));
    }

    private void handleType(RustModule at, Manifest.Module module, Declared it) {
        Declaration declaration = it.declaration();
        Claimed methods = new Claimed("the methods of `" + it.key() + "`");
        for (String fixed : List.of("new", "decode", "decoder", "encode")) {
            methods.claim(fixed, "the generated `" + fixed + "`");
        }
        List<Manifest.Field> fields = declaration.fields();
        List<String> readers = new ArrayList<>();
        for (Manifest.Field field : fields) {
            String what = "field `" + it.key() + "." + field.name() + "`";
            readers.add(methods.claim(RustNames.identifier(field.name(), what), what));
        }
        handleStruct(at, it, "A value of `" + it.key() + "`, held where the library made it.",
                methods);
        Manifest.Construct construct = Declaration.built(declaration);
        if (construct != null) {
            construct(at, module, it, fields, construct);
        }
        decode(at, it, declaration.decode());
        encode(at, it, declaration.encode());
        for (int field = 0; field < fields.size(); field++) {
            reader(at, module, it, fields.get(field), readers.get(field));
        }
        at.items.append("}\n");
    }

    /** {@code new}: the value, or the invariant it does not hold as an issue. */
    private void construct(RustModule at, Manifest.Module module, Declared it,
                           List<Manifest.Field> fields, Manifest.Construct construct) {
        List<Crossing> takes = helds(module, construct.takes(), Manifest.Way.GIVEN);
        if (takes == null) {
            return;
        }
        takes.forEach(Crossing::write);
        Claimed claimed = new Claimed("the parameters of `" + it.key()
                + "::new`");
        claimed.claim("run", "the run it is made in");
        List<String> names = new ArrayList<>();
        for (Manifest.Field field : fields) {
            String what = "field `" + it.key() + "." + field.name() + "`";
            names.add(claimed.claim(RustNames.identifier(field.name(), what), what));
        }
        List<String> parameters = new ArrayList<>(List.of("run: &mut crate::Run<'run>"));
        for (int field = 0; field < takes.size(); field++) {
            parameters.add(names.get(field) + ": " + takes.get(field).view());
        }
        String function = symbol(construct.function());
        StringBuilder body = new StringBuilder("        let library = run.library();\n");
        List<String> handed = given(body, "        ", names, takes);
        body.append("        let mut reading: rt::Word = std::ptr::null();\n");
        handed.add("&mut reading");
        body.append("        run.call(|| unsafe { (library.symbols.").append(function)
                .append(")(").append(String.join(", ", handed)).append(") })?;\n");
        body.append("        // SAFETY: the library answered the reading, and the value it built, in"
                + " this run.\n");
        body.append("        Ok(crate::Construction::of(unsafe {\n");
        body.append("            library.words.reading(reading, |value| {\n");
        body.append("                Self::__held(library, value.as_ptr().cast_const())\n");
        body.append("            })\n");
        body.append("        }))\n");
        at.items.append("""

                    /// A value of `%s`, or the issue where what is handed over does not hold what
                    /// the type states: the one [`Self::decode`] answers for the same value.
                    ///
                    /// # Errors
                    ///
                    /// What the call comes to where it answers neither; [`crate::Failure::Foreign`]
                    /// where another library made a value handed over.
                    pub fn new(%s) -> Result<crate::Construction<Self>, crate::Failure> {
                %s    }
                """.formatted(it.key(), String.join(", ", parameters), body));
    }

    /** {@code decode}: a value of the type read out of its external form, or the issues found in it. */
    private void decode(RustModule at, Declared it, @Nullable Function decode) {
        if (decode == null) {
            return;
        }
        at.items.append("""

                    /// A value of `%s` read out of its external form, or the issues found in it.
                    ///
                    /// # Errors
                    ///
                    /// What the call comes to where it answers neither.
                    pub fn decode(run: &mut crate::Run<'run>, json: &str)
                        -> Result<crate::Reading<Self>, crate::Failure> {
                        let library = run.library();
                        let length = i64::try_from(json.len()).expect("text's length is a 64-bit count");
                        let mut reading: rt::Word = std::ptr::null();
                        run.call(|| unsafe {
                            (library.symbols.%s)(json.as_ptr(), length, &mut reading)
                        })?;
                        // SAFETY: the library answered the reading, and the value it read, in this run.
                        Ok(unsafe {
                            library.words.reading(reading, |value| {
                                Self::__held(library, value.as_ptr().cast_const())
                            })
                        })
                    }

                    /// [`Self::decode`] as a raoh decoder of what a host decoded, reading in the run
                    /// `decoding` lends: composed with a host's own decoders, its issues come back
                    /// with theirs, at the path it is reached at.
                    pub fn decoder<'a>(
                        decoding: &'a crate::Decoding<'_, 'run>,
                    ) -> impl crate::raoh::Decoder<crate::raoh::json::Json, Output = Self> + 'a {
                        decoding.reading(Self::decode)
                    }
                """.formatted(it.key(), symbol(decode)));
    }

    /** {@code encode}: the value in its external form. */
    private void encode(RustModule at, Declared it, @Nullable Function encode) {
        if (encode == null) {
            return;
        }
        at.items.append("""

                    /// This value in the external form of `%s`.
                    pub fn encode(&self) -> String {
                        let (library, value) = self.held.own();
                        // SAFETY: the value is its library's and good for `'run`, and the text is
                        // read before anything else is made.
                        unsafe { library.words.text((library.symbols.%s)(value)) }
                    }
                """.formatted(it.key(), symbol(encode)));
    }

    private void reader(RustModule at, Manifest.Module module, Declared it, Manifest.Field field,
                        String name) {
        Manifest.Read read = field.read().available();
        if (read == null) {
            return;
        }
        Crossing crossing = held(module, read.answers(), Manifest.Way.HANDED);
        if (crossing == null) {
            return;
        }
        crossing.write();
        StringBuilder body = new StringBuilder("        let (library, value) = self.held.own();\n");
        List<String> rooms = rooms(body, "        ", crossing.words());
        List<String> handed = new ArrayList<>(List.of("value"));
        rooms.forEach(room -> handed.add("&mut " + room));
        body.append("        // SAFETY: the value is its library's and good for `'run`, and so is what it"
                + " holds.\n");
        body.append("        unsafe { (library.symbols.").append(symbol(read.function())).append(")(")
                .append(String.join(", ", handed)).append(") };\n");
        body.append("        ").append(crossing.of(rooms)).append("\n");
        at.items.append("""

                    /// The `%s` of this value.
                    pub fn %s(&self) -> %s {
                %s    }
                """.formatted(field.name(), name, crossing.owned(), body));
    }

    // ---------------------------------------------------------------------------------------------
    // A sum.

    private void sum(RustModule at, Manifest.Module module, Declared it, Declaration.Sum sum) {
        Claimed methods = new Claimed("the methods of `" + it.key() + "`");
        for (String fixed : List.of("case", "decode", "decoder", "encode")) {
            methods.claim(fixed, "the generated `" + fixed + "`");
        }
        handleStruct(at, it, "A value of `" + it.key() + "`: one of its cases, which `case` says.",
                methods);
        decode(at, it, sum.decode());
        encode(at, it, sum.encode());
        List<CaseArm> arms = arms(it, sum);
        if (arms != null) {
            StringBuilder matched = new StringBuilder();
            for (int place = 0; place < arms.size(); place++) {
                CaseArm arm = arms.get(place);
                matched.append("            ").append(place).append(" => ").append(it.name())
                        .append("Case::").append(arm.variant()).append(arm.made().isEmpty() ? ""
                                : "(" + arm.made() + ")").append(",\n");
            }
            at.items.append("""

                        /// Which case this value is, as the value of that case.
                        pub fn case(&self) -> %sCase%s {
                            let (library, value) = self.held.own();
                            // SAFETY: the value is its library's and good for `'run`.
                            match unsafe { (library.symbols.%s)(value) } {
                    %s            _ => unreachable!("the library answered a case `%s` does not have"),
                            }
                        }
                    """.formatted(it.name(), lifetime(arms), symbol(Objects.requireNonNull(
                    sum.which())), matched, it.key()));
        }
        at.items.append("}\n");
        if (arms != null) {
            StringBuilder variants = new StringBuilder();
            for (CaseArm arm : new LinkedHashSet<>(arms)) {
                variants.append("    ").append(arm.variant())
                        .append(arm.holds().isEmpty() ? "" : "(" + arm.holds() + ")").append(",\n");
            }
            at.items.append("""

                    /// The case a value of `%s` is, holding the value of that case.
                    pub enum %sCase%s {
                    %s}
                    """.formatted(it.key(), it.name(), lifetime(arms), variants));
        }
        // A value of a case, or of a narrower sum, is a value of the sum as it is.
        Set<String> cases = cases(sum);
        for (Declared other : declared.values()) {
            boolean within = switch (other.declaration()) {
                case Declaration.Sum narrower -> other != it && cases.containsAll(cases(narrower))
                        && !cases(narrower).equals(cases);
                default -> cases.contains(other.key());
            };
            if (within) {
                at.items.append("""

                        impl<'run> From<%s<'run>> for %s<'run> {
                            fn from(it: %s<'run>) -> Self {
                                %s { held: it.held }
                            }
                        }
                        """.formatted(other.type(), it.name(), other.type(), it.name()));
            }
        }
    }

    /** {@code <'run>} where a case holds a value of the run, and nothing where none does. */
    private static String lifetime(List<CaseArm> arms) {
        return arms.stream().anyMatch(it -> it.holds().contains("'run")) ? "<'run>" : "";
    }

    /** One case of a sum as {@code case} answers it: its variant, what it holds, and how it is made. */
    private record CaseArm(String variant, String holds, String made) {
    }

    /** The variant every case of a sum the model keeps is, holding the value as the sum. */
    private static final String KEPT = "Kept";

    /**
     * Each case of {@code sum} in the order its {@code which} counts them, or null where nothing
     * says which case a value is. A case the model keeps, a declared type it does not publish, is
     * {@value #KEPT}, holding the value as the sum, as the PHP binding holds one as the sum's own
     * class.
     *
     * @throws NotBindable where a case has no variant this binding can write, a name Rust will not
     *                     take or one two cases share: which case a value is has no other way to a
     *                     host
     */
    private @Nullable List<CaseArm> arms(Declared of, Declaration.Sum sum) {
        if (sum.which() == null) {
            return null;
        }
        List<CaseArm> arms = new ArrayList<>();
        Set<String> variants = new java.util.HashSet<>();
        CaseArm kept = new CaseArm(KEPT, of.type() + "<'run>", "*self");
        for (Case.Declared each : sum.cases()) {
            Declared it = declared.get(each.module() + "." + each.name());
            CaseArm arm = it == null ? kept : new CaseArm(it.name(), it.type() + "<'run>",
                    "unsafe { " + it.type() + "::__held(library, value) }");
            if (!RustNames.takes(arm.variant())) {
                throw new NotBindable("a case of `" + of.key() + "` would be the variant `"
                        + arm.variant() + "`, which Rust takes for no name");
            }
            if (!variants.add(arm.variant()) && arm != kept) {
                throw new NotBindable("two cases of `" + of.key() + "` would both be `"
                        + arm.variant() + "` where a host is told which case a value is");
            }
            arms.add(arm);
        }
        boolean keeps = arms.contains(kept);
        if (keeps && arms.stream().anyMatch(it -> it != kept && it.variant().equals(KEPT))) {
            throw new NotBindable("a case of `" + of.key() + "` is called `" + KEPT
                    + "`, which is what a case the model keeps is told to a host as");
        }
        return arms;
    }

    /**
     * What a value of a union that is a primitive holds, read out through {@code read}
     * and made as {@code whole} makes one: the word read first, so that what reads it and what
     * makes of it are two blocks and not one inside the other.
     */
    private static String carried(String read, Crossing.Whole whole) {
        // Read as the case the library said the value is, which it answers it is.
        String word = "{ let mut held = unsafe { std::mem::zeroed() }; if unsafe { (library.symbols."
                + read + ")(value, &mut held) } == 0 { unreachable!(\"the library read a value as a"
                + " case it said it is not\") } held }";
        String made = whole.of(List.of("held"));
        return made.equals("held") ? word : "{ let held = " + word + "; " + made + " }";
    }

    private static Set<String> cases(Declaration.Sum sum) {
        return sum.cases().stream().map(it -> it.module() + "." + it.name())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    // ---------------------------------------------------------------------------------------------
    // Behaviors and values.

    private void behaviors(RustModule at, Manifest.Module module) {
        for (Manifest.Behavior behavior : module.behaviors()) {
            Manifest.Call call = behavior.call().available();
            if (call == null) {
                continue;
            }
            String key = module.name() + "." + behavior.name();
            if (!requiresOf(key).isEmpty()) {
                continue;
            }
            List<Crossing> takes = helds(module, call.crossings().takes(), Manifest.Way.GIVEN);
            Crossing answers = answered(module, behavior.answers(), call.crossings().answers());
            if (takes == null || answers == null) {
                continue;
            }
            String what = "behavior `" + key + "`";
            String name = at.values.claim(RustNames.identifier(behavior.name(), what), what);
            Claimed claimed = new Claimed("the parameters of " + what);
            claimed.claim("run", "the run it is called in");
            List<String> names = switch (behavior.parameters()) {
                case Manifest.Parameters.Named named -> named.parameters().stream()
                        .map(it -> claimed.claim(RustNames.identifier(it.name(),
                                "parameter `" + it.name() + "` of " + what),
                                "parameter `" + it.name() + "`"))
                        .toList();
                case Manifest.Parameters.Positional positional -> java.util.stream.IntStream
                        .range(0, positional.types().size()).mapToObj(it -> "input" + it).toList();
            };
            at.items.append(call("Calls " + what + ".", name, names, takes, answers,
                    call.function(), "std::ptr::null()"));
        }
    }

    private void values(RustModule at, Manifest.Module module) {
        for (Manifest.PublishedValue value : module.values()) {
            Manifest.Call read = value.read().available();
            if (read == null) {
                continue;
            }
            Crossing answers = held(module, read.crossings().answers(), Manifest.Way.HANDED);
            if (answers == null) {
                continue;
            }
            String what = "value `" + module.name() + "." + value.name() + "`";
            String name = at.values.claim(RustNames.identifier(value.name(), what), what);
            at.items.append(call("Reads " + what + ".", name, List.of(), List.of(), answers,
                    read.function(), null));
        }
    }

    /** What constructing {@code key} requires injected, in order, and nothing where it requires nothing. */
    private List<Manifest.Required> requiresOf(String key) {
        for (Manifest.Module module : manifest.modules()) {
            for (Manifest.Construction construction : module.constructions()) {
                if (key.equals(module.name() + "." + construction.name())) {
                    return construction.requires();
                }
            }
        }
        return List.of();
    }

    /**
     * A function called {@code name}, calling {@code function} in the run it is handed and answering
     * what it wrote. {@code requirements} is what a behavior is called with first, and null for a
     * value, which is called with nothing more.
     */
    private String call(String doc, String name, List<String> names, List<Crossing> takes,
                        Crossing answers, Function function, @Nullable String requirements) {
        return call(doc, "", "pub fn " + name + "<'run>", "", "", names, takes, answers, function,
                requirements);
    }

    /**
     * A function declared as {@code declared}, indented by {@code indent}, calling {@code function}
     * in the run it is handed and answering what it wrote. {@code receiver} is what it takes ahead
     * of the run, {@code preamble} what it works out first, and {@code requirements} what a
     * behavior is called with first, or null for a value, which is called with nothing more.
     */
    private String call(String doc, String indent, String declared, String receiver,
                        String preamble, List<String> names, List<Crossing> takes, Crossing answers,
                        Function function, @Nullable String requirements) {
        written(takes, answers);
        List<String> parameters = new ArrayList<>(List.of(receiver + "run: &mut crate::Run<'run>"));
        for (int at = 0; at < takes.size(); at++) {
            parameters.add(names.get(at) + ": " + takes.get(at).view());
        }
        String inner = indent + "    ";
        StringBuilder body = new StringBuilder(inner + "let library = run.library();\n");
        body.append(preamble.lines().map(it -> inner + it + "\n").collect(Collectors.joining()));
        List<String> handed = new ArrayList<>();
        if (requirements != null) {
            handed.add(requirements);
        }
        handed.addAll(given(body, inner, names, takes));
        List<String> rooms = rooms(body, inner, answers.words());
        rooms.forEach(room -> handed.add("&mut " + room));
        body.append(inner).append("run.call(|| unsafe { (library.symbols.").append(symbol(function))
                .append(")(").append(String.join(", ", handed)).append(") })?;\n");
        body.append(inner).append("Ok(").append(answers.of(rooms)).append(")\n");
        return "\n" + indent + "/// " + doc + "\n" + indent + declared + "("
                + String.join(", ", parameters) + ") -> Result<" + answers.owned()
                + ", crate::Failure> {\n" + body + indent + "}\n";
    }

    /**
     * Writes into {@code body} the words handing each of {@code names} over as its crossing says,
     * each into a local of its own before the call, and answers the locals in order.
     */
    private static List<String> given(StringBuilder body, String indent, List<String> names,
                                      List<Crossing> takes) {
        List<String> handed = new ArrayList<>();
        int word = 0;
        for (int at = 0; at < takes.size(); at++) {
            for (String expression : takes.get(at).given(names.get(at))) {
                String local = "given" + word++;
                body.append(indent).append("let ").append(local).append(" = ").append(expression)
                        .append(";\n");
                handed.add(local);
            }
        }
        return handed;
    }

    /** Writes into {@code body} room for each of {@code words}, and answers what each is called. */
    private static List<String> rooms(StringBuilder body, String indent, List<Word> words) {
        List<String> rooms = new ArrayList<>();
        for (int at = 0; at < words.size(); at++) {
            String room = "answer" + at;
            body.append(indent).append("let mut ").append(room).append(": ")
                    .append(Crossing.word(words.get(at))).append(" = ")
                    .append(Crossing.nothing(words.get(at))).append(";\n");
            rooms.add(room);
        }
        return rooms;
    }

    // ---------------------------------------------------------------------------------------------
    // A behavior as an application holds one.

    /**
     * The type a behavior is written as: a trait a host implements, with the type an implementation
     * is made into beside it, where the library asks a host to implement the behavior; and
     * otherwise a type bound to what the behavior requires.
     *
     * @param type the name of the trait or the type, in its module
     */
    private record BehaviorType(String module, String name, List<String> path, String type,
                                boolean injected) {

        String key() {
            return module + "." + name;
        }

        /** What stands for the behavior where another requires it, from the root of the crate. */
        String requirement() {
            return "crate::" + String.join("::", path) + "::" + type
                    + (injected ? IMPLEMENTATION : "");
        }
    }

    /** What the type an implementation of a behavior is made into is called, after the trait. */
    private static final String IMPLEMENTATION = "Implementation";

    /**
     * Which behaviors are written as a type, of every module: each a host implements and can be
     * handed across to, and each published behavior a host can call whose every requirement has a
     * type too, since binding it hands one of each over.
     *
     * <p>The type's name is this generator's, the behavior's made capital, as the PHP binding names
     * a behavior's class. A behavior a host has no way to implement or call has no type, and what
     * requires it has none either.
     *
     * <p>What is required is asked of the behaviors that have a type so far, not of the manifest: a
     * behavior out of a host's reach requires nothing a host has to hand over. A behavior that
     * requires nothing and that none of those requires is called as a function of its
     * module, and its type adds nothing a host cannot do with that: it is set aside here and named
     * last ({@link #typesThatOnlyAdd}), and where its type's name is one Rust will not take, or
     * another type of the module has, it has no type and the binding is written. Every other
     * behavior is implemented, bound, handed over or called through its
     * type alone, so there the binding is refused, saying the name and what else has it, rather
     * than written with the behavior out of a host's reach.
     *
     * @throws NotBindable where the type of a behavior a host reaches only through it cannot be
     *                     named
     */
    private void behaviorTypes() {
        Map<String, BehaviorType> candidates = new LinkedHashMap<>();
        Map<String, List<Manifest.Required>> requires = new LinkedHashMap<>();
        for (Manifest.Module module : manifest.modules()) {
            List<String> path = RustNames.modulePath(module.name());
            for (Manifest.Injection injection : module.injections()) {
                if (implementable(module, injection)) {
                    BehaviorType it = new BehaviorType(module.name(), injection.name(), path,
                            RustNames.capitalized(injection.name()), true);
                    candidates.put(it.key(), it);
                    requires.put(it.key(), List.of());
                }
            }
            for (Manifest.Behavior behavior : module.behaviors()) {
                if (callable(module, behavior)) {
                    BehaviorType it = new BehaviorType(module.name(), behavior.name(), path,
                            RustNames.capitalized(behavior.name()), false);
                    candidates.put(it.key(), it);
                    requires.put(it.key(), requiresOf(it.key()));
                }
            }
        }
        boolean dropped = true;
        while (dropped) {
            dropped = candidates.values().removeIf(it -> requires.get(it.key()).stream()
                    .anyMatch(each -> !candidates.containsKey(each.key())));
        }
        Set<String> required = new LinkedHashSet<>();
        for (BehaviorType it : candidates.values()) {
            requires.get(it.key()).forEach(each -> required.add(each.key()));
        }
        // Nothing requires what is set aside here, so nothing else goes with it.
        candidates.values().removeIf(it -> {
            boolean adds = !it.injected() && requires.get(it.key()).isEmpty()
                    && !required.contains(it.key());
            if (adds) {
                onlyAdding.add(it);
            }
            return adds;
        });
        for (BehaviorType it : candidates.values()) {
            String what = "the type of behavior `" + it.key() + "`";
            for (String name : names(it)) {
                if (!aTypeName(name)) {
                    throw new NotBindable(what + " would be `" + name
                            + "`, which Rust takes for no type's name");
                }
                moduleAt(it.path()).types.claim(name, what);
            }
        }
        behaviorTypes.putAll(candidates);
    }

    /**
     * The types of behaviors that are functions of their module whatever becomes of their type, in
     * the order the manifest lists them. Named once everything a host cannot go without is.
     */
    private final List<BehaviorType> onlyAdding = new ArrayList<>();

    /**
     * Writes the type of each behavior whose type only adds to what a host can do, where its name
     * is one Rust takes and nothing else of the module has: asked once every module is written,
     * so that whatever a host reaches something through has its name first, and one of these
     * gives way to it in whatever order the two are come to.
     */
    private void typesThatOnlyAdd() {
        Map<String, Long> spelt = new LinkedHashMap<>();
        for (BehaviorType it : onlyAdding) {
            spelt.merge(String.join("::", it.path()) + "::" + it.type(), 1L, Long::sum);
        }
        for (BehaviorType it : onlyAdding) {
            RustModule at = moduleAt(it.path());
            if (!aTypeName(it.type()) || at.types.has(it.type())
                    || spelt.get(String.join("::", it.path()) + "::" + it.type()) > 1) {
                continue;
            }
            at.types.claim(it.type(), "the type of behavior `" + it.key() + "`");
            Manifest.Module module = modules.get(it.module());
            bound(at, module, module.behaviors().stream()
                    .filter(each -> each.name().equals(it.name())).findFirst().orElseThrow(), it);
        }
    }

    /** Whether Rust takes {@code name} for a type as it is written, with nothing before it. */
    private static boolean aTypeName(String name) {
        return RustNames.takes(name) && !RustNames.identifier(name, name).startsWith("r#");
    }

    /** The names the type of {@code it} takes in its module. */
    private static List<String> names(BehaviorType it) {
        return it.injected() ? List.of(it.type(), it.type() + IMPLEMENTATION) : List.of(it.type());
    }

    /** Whether a host can be handed what {@code injection} takes and hand back what it answers. */
    private boolean implementable(Manifest.Module module, Manifest.Injection injection) {
        return helds(module, injection.crossings().takes(), Manifest.Way.HANDED) != null
                && held(module, injection.crossings().answers(), Manifest.Way.GIVEN) != null;
    }

    /** Whether a host can call {@code behavior}, handing over what it takes and handed what it answers. */
    private boolean callable(Manifest.Module module, Manifest.Behavior behavior) {
        Manifest.Call call = behavior.call().available();
        return call != null
                && helds(module, call.crossings().takes(), Manifest.Way.GIVEN) != null
                && answered(module, behavior.answers(), call.crossings().answers()) != null;
    }

    /** The names a behavior's parameters are written under, the run's name taken already. */
    private static List<String> parameterNames(Manifest.Parameters parameters, String what,
                                               String... taken) {
        Claimed claimed = new Claimed("the parameters of " + what);
        for (String it : taken) {
            claimed.claim(it, "the generated `" + it + "`");
        }
        return switch (parameters) {
            case Manifest.Parameters.Named named -> named.parameters().stream()
                    .map(it -> claimed.claim(RustNames.identifier(it.name(),
                            "parameter `" + it.name() + "` of " + what),
                            "parameter `" + it.name() + "`"))
                    .toList();
            case Manifest.Parameters.Positional positional -> java.util.stream.IntStream
                    .range(0, positional.types().size()).mapToObj(it -> "input" + it).toList();
        };
    }

    /**
     * The trait a host implements {@code injection} as, the type an implementation is made into
     * that the library calls it through, and the function the library calls: it makes Rust values
     * of what the library handed over, calls the implementation in the run of the call that
     * reached it, and writes what it answered through the room the library handed over.
     */
    private void injected(RustModule at, Manifest.Module module, Manifest.Injection injection,
                          BehaviorType it) {
        List<Crossing> takes = Objects.requireNonNull(helds(module, injection.crossings().takes(), Manifest.Way.HANDED));
        Crossing answers = Objects.requireNonNull(held(module, injection.crossings().answers(), Manifest.Way.GIVEN));
        written(takes, answers);
        String what = "behavior `" + it.key() + "`";
        List<String> names = parameterNames(new Manifest.Parameters.Named(injection.parameters()),
                what, "run", "self");
        String trait = it.type();
        String implementation = trait + IMPLEMENTATION;
        String dispatch = "__" + trait + "Dispatch";
        String entry = "__" + trait + "_implementation";
        symbols.putIfAbsent(injection.implement(), "rt::ImplementFn");

        List<String> parameters = new ArrayList<>();
        for (int place = 0; place < takes.size(); place++) {
            parameters.add(names.get(place) + ": " + takes.get(place).owned());
        }
        // What the library calls: what it was handed first, what the behavior takes, and room for
        // what it answers, as the manifest says the implementation's type is.
        List<String> cParameters = new ArrayList<>();
        List<String> handed = new ArrayList<>();
        List<String> rooms = new ArrayList<>();
        for (Parameter parameter : injection.implementation().takes()) {
            if (parameter.word() == Word.USERDATA && parameter.mode() == Parameter.Mode.GIVEN
                    && cParameters.isEmpty()) {
                cParameters.add("userdata: *mut std::ffi::c_void");
            } else if (parameter.mode() == Parameter.Mode.GIVEN) {
                String name = "handed" + handed.size();
                handed.add(name);
                cParameters.add(name + ": " + Crossing.word(parameter.word()));
            } else {
                String name = "answer" + rooms.size();
                rooms.add(name);
                cParameters.add(name + ": *mut " + Crossing.word(parameter.word()));
            }
        }
        StringBuilder made = new StringBuilder();
        int word = 0;
        List<String> arguments = new ArrayList<>();
        for (int place = 0; place < takes.size(); place++) {
            int wide = takes.get(place).words().size();
            made.append("        let ").append(names.get(place)).append(" = ")
                    .append(takes.get(place).of(handed.subList(word, word + wide))).append(";\n");
            word += wide;
            arguments.add(names.get(place));
        }
        String written = answer(answers, rooms, "        ");
        at.items.append("""

                /// What implements `%s`, which the library asks a host to implement. Made into a
                /// [`%s`], it is handed to what requires the behavior, and the library calls
                /// `apply` wherever what was bound to it reaches the behavior.
                pub trait %s {
                    /// Answers `%s` in `run`, the run of the call that reached it. A failure answered
                    /// here comes back out of that call, as a panic here does.
                    fn apply<'run>(&self, run: &mut crate::Run<'run>%s) -> Result<%s, crate::HostError>;
                }

                #[doc(hidden)]
                pub struct %s<'a> {
                    library: &'a crate::Library,
                    implementation: Box<dyn %s + 'a>,
                }

                /// An implementation of `%s`, made into a capability the library calls it through.
                pub struct %s<'a> {
                    implemented: rt::Implemented<%s<'a>>,
                }

                impl<'a> %s<'a> {
                    /// `implementation`, as `library` calls it.
                    pub fn new(library: &'a crate::Library, implementation: impl %s + 'a) -> Self {
                        let dispatch = %s { library, implementation: Box::new(implementation) };
                        // SAFETY: the function is the library's making a capability of `%s`, and the
                        // entry below is of the type its implementation is, reading the dispatch.
                        let implemented = unsafe {
                            rt::Implemented::new(
                                rt::Loaded::runtime(library),
                                library.symbols.%s,
                                %s as *const std::ffi::c_void,
                                dispatch,
                            )
                        };
                        %s { implemented }
                    }
                %s}

                // SAFETY: the capability and the runtime are those of what it wraps.
                unsafe impl rt::Requirement for %s<'_> {
                    fn capability(&self) -> std::ptr::NonNull<rt::Capability> {
                        rt::Requirement::capability(&self.implemented)
                    }

                    fn made(&self) -> Option<rt::Made> {
                        rt::Requirement::made(&self.implemented)
                    }
                }

                unsafe extern "C" fn %s(%s) -> u32 {
                    // SAFETY: what the library hands first is what the capability was made with, the
                    // dispatch, which lives for as long as the capability may be called.
                    let dispatch = unsafe { &*userdata.cast::<%s<'_>>() };
                    let library = dispatch.library;
                    rt::implemented(library, |run| {
                %s        let answer = dispatch.implementation.apply(run%s)
                            .map_err(|error| Box::new(rt::CallbackFailure::Host(error)) as rt::HostError)?;
                %s        Ok(())
                    })
                }
                """.formatted(it.key(), implementation, trait, it.key(),
                parameters.stream().map(p -> ", " + p).collect(Collectors.joining()),
                answers.owned(), dispatch, trait, it.key(), implementation, dispatch,
                implementation, trait, dispatch, it.key(), injection.implement(), entry,
                implementation, examples(it, injection), implementation, entry,
                String.join(", ", cParameters), dispatch,
                made, arguments.stream().map(a -> ", " + a).collect(Collectors.joining()),
                written));
    }

    /**
     * What the type an implementation of {@code injection} is made into says of the behavior's
     * rows: {@code examples}, listing them as the manifest does, and {@code evaluate}, running one
     * against the implementation and answering what it came to. There is no third that runs every
     * row: what an implementation answers from is what a test arranges around it, and the test
     * that changes that between rows is the one that owns the loop, as the JVM's
     * {@code BoundExamples} leaves it.
     *
     * <p>A row is run through its function with the implementation's own capability first, laid
     * out as a behavior bound to it lays it out ({@code rt::Bound}), which refuses one another
     * runtime made. Whether the answer keeps the row is the library's to say; what comes back of
     * the answer is its external form, for a report, and nothing here compares it.
     */
    private String examples(BehaviorType it, Manifest.Injection injection) {
        StringBuilder rows = new StringBuilder();
        StringBuilder arms = new StringBuilder();
        for (Manifest.Example example : injection.examples()) {
            String identity = switch (example.identity()) {
                case Manifest.RowIdentity.Named(String name) ->
                        "crate::RowIdentity::Named(" + RustNames.literal(name) + ")";
                case Manifest.RowIdentity.Unnamed(int ordinal) ->
                        "crate::RowIdentity::Unnamed(" + ordinal + ")";
            };
            String kind = switch (example.row()) {
                case Manifest.Row.Asserted(Manifest.Reach<Function> run) ->
                        run.available() == null ? "crate::RowKind::NotComparable" : "crate::RowKind::Asserted";
                case Manifest.Row.Owed owed -> "crate::RowKind::Owed";
                case Manifest.Row.Unreproducible(String why) ->
                        "crate::RowKind::Unreproducible(" + RustNames.literal(why) + ")";
            };
            rows.append("            crate::Row::new(\n")
                    .append("                ").append(RustNames.literal(it.key())).append(",\n")
                    .append("                ").append(example.at()).append(",\n")
                    .append("                ").append(identity).append(",\n")
                    .append("                ").append(kind).append(",\n")
                    .append("            ),\n");
            switch (example.row()) {
                case Manifest.Row.Asserted asserted when asserted.run().available() != null ->
                        arms.append("""
                                    %s => {
                                        let mut kept = crate::RowOutcome::UNWRITTEN;
                                        let mut answer: rt::Word = std::ptr::null();
                                        // SAFETY: the function is the row's, handed what it takes.
                                        let called = run.call(|| unsafe {
                                            (library.symbols.%s)(capabilities, &mut kept, &mut answer)
                                        });
                                        // SAFETY: read only where the call answered and wrote the
                                        // answer, a string of this run.
                                        crate::RowOutcome::asserted(called, kept, answer, |answer| unsafe {
                                            library.words.text(answer)
                                        })
                                    }
                        """.formatted(example.at(),
                                symbol(Objects.requireNonNull(asserted.run().available()))));
                case Manifest.Row.Owed(Function run) -> arms.append("""
                                    %s => {
                                        let mut answer: rt::Word = std::ptr::null();
                                        // SAFETY: the function is the row's, handed what it takes.
                                        let called = run.call(|| unsafe {
                                            (library.symbols.%s)(capabilities, &mut answer)
                                        });
                                        // SAFETY: read only where the call answered and wrote the
                                        // answer, a string of this run.
                                        crate::RowOutcome::owed(called, answer, |answer| unsafe {
                                            library.words.text(answer)
                                        })
                                    }
                        """.formatted(example.at(), symbol(run)));
                default -> {
                }
            }
        }
        String evaluated = arms.isEmpty() ? """
                        let _ = run;
                        crate::RowOutcome::not_run(row)
                """ : """
                        // A row with nothing to run binds nothing: there is nothing to hand.
                        if !matches!(row.kind(), crate::RowKind::Asserted | crate::RowKind::Owed) {
                            return crate::RowOutcome::not_run(row);
                        }
                        let library = run.library();
                        let runtime = rt::Loaded::runtime(library);
                        let handed: [&dyn rt::Requirement; 1] = [self];
                        // SAFETY: nothing is bound, and what is laid out is this implementation's own
                        // capability, first, as a row's function takes it.
                        let bound = unsafe { rt::Bound::new(runtime, None, &handed) };
                        let capabilities = match bound.requirements(runtime) {
                            Ok(capabilities) => capabilities,
                            Err(failure) => return crate::RowOutcome::Ended(failure),
                        };
                        match row.at() {
                %s            _ => crate::RowOutcome::not_run(row),
                        }
                """.formatted(arms);
        return """

                    /// The rows of `%s`, in the order they are written, which [`Self::evaluate`] runs
                    /// one of.
                    pub fn examples() -> &'static [crate::Row] {
                        const ROWS: &[crate::Row] = &[
                %s        ];
                        ROWS
                    }

                    /// What `row`, one of [`Self::examples`], comes to with this implementation answering
                    /// it, run in `run`: whether the answer keeps the row, as the library's equality says,
                    /// and the answer in external form for a report; the answer alone where the row's is
                    /// owed; the failure where it ended without one, as a call reaching the implementation
                    /// would; or why the row has nothing to run.
                    ///
                    /// One row, once: what the implementation answers from is what the caller arranges
                    /// around it, and the caller owns the loop.
                    ///
                    /// # Panics
                    ///
                    /// Where `row` is not one of [`Self::examples`], and where the implementation
                    /// panicked, which is raised again here, as a call reaching it raises it.
                    pub fn evaluate<'run>(&self, run: &mut crate::Run<'run>, row: &crate::Row) -> crate::RowOutcome {
                        assert!(Self::examples().contains(row), "{row} is not a row of `%s`");
                %s    }
                """.formatted(it.key(), rows, it.key(), evaluated);
    }

    /**
     * The type an application binds {@code behavior} through and calls it on: {@code bind}, taking
     * what stands for each behavior it requires, or {@code new} where it requires none, and
     * {@code call}, calling it with the capabilities of what it was bound to, in the caller's run.
     */
    private void bound(RustModule at, Manifest.Module module, Manifest.Behavior behavior,
                       BehaviorType it) {
        Manifest.Call call = Objects.requireNonNull(behavior.call().available());
        List<Crossing> takes = Objects.requireNonNull(helds(module, call.crossings().takes(), Manifest.Way.GIVEN));
        Crossing answers = Objects.requireNonNull(answered(module, behavior.answers(), call.crossings().answers()));
        String what = "behavior `" + it.key() + "`";
        List<String> names = parameterNames(behavior.parameters(), what, "run", "self");
        List<Manifest.Required> requires = requiresOf(it.key());
        Manifest.Construction construction = null;
        for (Manifest.Module each : manifest.modules()) {
            for (Manifest.Construction c : each.constructions()) {
                if ((each.name() + "." + c.name()).equals(it.key())) {
                    construction = c;
                }
            }
        }
        String bind = construction == null || construction.bind() == null ? "None"
                : "Some(library.symbols." + symbol(construction.bind()) + ")";
        // A requirement is named after the behavior it is where no other is of that name, and
        // after its place otherwise, as the PHP binding names one.
        Map<String, Long> counted = requires.stream().collect(Collectors.groupingBy(
                Manifest.Required::name, Collectors.counting()));
        List<String> requirementNames = new ArrayList<>();
        List<String> requirementParameters = new ArrayList<>();
        for (int place = 0; place < requires.size(); place++) {
            Manifest.Required required = requires.get(place);
            String name = counted.get(required.name()) == 1 && RustNames.takes(required.name())
                    && !RustNames.identifier(required.name(), required.name()).startsWith("r#")
                    && !required.name().equals("library")
                    ? required.name() : "dependency" + place;
            requirementNames.add(name);
            requirementParameters.add(", " + name + ": &'a "
                    + behaviorTypes.get(required.key()).requirement() + "<'_>");
        }
        String constructor = requires.isEmpty() ? """
                    /// `%s`, which requires nothing.
                    pub fn new(library: &'a crate::Library) -> Self {
                """.formatted(it.key()) : """
                    /// `%s`, bound to what stands for each behavior it requires.
                    pub fn bind(library: &'a crate::Library%s) -> Self {
                """.formatted(it.key(), String.join("", requirementParameters));
        at.items.append("""

                /// `%s` as an application holds it: bound to what stands for each behavior it
                /// requires, which each call is made with.
                pub struct %s<'a> {
                    bound: rt::Bound<'a>,
                }

                impl<'a> %s<'a> {
                %s        let requires: [&'a dyn rt::Requirement; %s] = [%s];
                        // SAFETY: the function is the library's making the capability of `%s`, and
                        // what is handed stands for what it requires, in order.
                        let bound = unsafe { rt::Bound::new(rt::Loaded::runtime(library), %s, &requires) };
                        %s { bound }
                    }
                """.formatted(it.key(), it.type(), it.type(), constructor, requires.size(),
                String.join(", ", requirementNames), it.key(), bind, it.type()));
        at.items.append(call("Calls `" + it.key() + "` with what this was bound to.", "    ",
                "pub fn call<'run>", "&self, ",
                "let requirements = self.bound.requirements(rt::Loaded::runtime(library))?;",
                names, takes, answers, call.function(), "requirements"));
        at.items.append("""
                }

                // SAFETY: the capability and the runtime are those of what it wraps.
                unsafe impl rt::Requirement for %s<'_> {
                    fn capability(&self) -> std::ptr::NonNull<rt::Capability> {
                        rt::Requirement::capability(&self.bound)
                    }

                    fn made(&self) -> Option<rt::Made> {
                        rt::Requirement::made(&self.bound)
                    }
                }
                """.formatted(it.type()));
    }

    // ---------------------------------------------------------------------------------------------
    // The crate.

    /** Everything written in the crate's modules, which what the crate root holds is asked of. */
    private String modulesWritten() {
        return tree.values().stream().map(it -> it.items.toString() + it.named).collect(Collectors.joining());
    }

    private void library() throws IOException {
        RustModule root = tree.get(List.of());
        StringBuilder modules = new StringBuilder();
        for (String child : root.children) {
            modules.append("pub mod ").append(child).append(";\n");
        }
        // The runtime's own functions for text, a Decimal, a temporal and a reading are loaded
        // where something reads them, and a binding whose values hold none of them has no field
        // nothing reads.
        boolean words = modulesWritten().contains("library.words.");
        String rust = header() + """
                //! The Rust binding of a Souther library built by souther-native-compiler: a module for
                //! each module of the model, and `Library`, which loads the library and opens a run
                //! of it.

                // The model's names are written as the model spells them, which is not always the
                // case Rust asks for, and a constructor takes as many fields as the type has.
                #![allow(non_snake_case, non_camel_case_types, clippy::too_many_arguments)]

                pub use souther_binding_runtime::{
                    AlreadyRunning, Construction, Date, DateTime, Decimal, Failure, HostError, Instant,
                    LoadError, NotADecimal, NotATemporal, NotRun, Reading, Row, RowIdentity, RowKind,
                    RowOutcome, Time, raoh,
                };

                mod __ffi;
                %s
                /// A run of the library, as every function of the binding takes one.
                pub type Run<'run> = souther_binding_runtime::Run<'run, Library>;

                /// A run as a closure is handed it, which derefs to the [`Run`].
                pub type Scope<'run, 'outer> = souther_binding_runtime::Scope<'run, 'outer, Library>;

                /// A run lent to the raoh decoders of one decode, which each type's `decoder` reads in.
                pub type Decoding<'d, 'run> = souther_binding_runtime::Decoding<'d, 'run, Library>;

                /// What the library numbers the statuses its functions answer.
                const STATUSES: &[(&str, u32)] = &[%s];

                /// Which manifest and declarations this binding was generated from, as their digest: a
                /// library that says another is refused by [`Library::load`].
                const SURFACE: [u8; souther_binding_runtime::SURFACE_LENGTH] = [%s];

                %s
                /// The library this binding was generated for, loaded from a path.
                pub struct Library {
                    pub(crate) symbols: __ffi::Symbols,
                %s    runtime: souther_binding_runtime::Runtime,
                    // Dropped last, unloading the library once nothing above can be called.
                    _native: souther_binding_runtime::NativeLibrary,
                }

                impl Library {
                    /// The library at `path`.
                    ///
                    /// # Safety
                    ///
                    /// `path` is a library built by souther-native-compiler: one that says it was
                    /// linked beside the manifest this binding was generated from is then that library,
                    /// and every function is called as what the manifest says it is.
                    ///
                    /// # Errors
                    ///
                    /// Where no library can be loaded from `path`, it is of another ABI generation
                    /// than the binding was generated for, it was linked beside another manifest and
                    /// declarations than this binding was generated from, or it has none of a
                    /// function the binding calls.
                    pub unsafe fn load(path: impl AsRef<std::path::Path>) -> Result<Self, LoadError> {
                        // SAFETY: what the caller says.
                        unsafe {
                            let native = souther_binding_runtime::NativeLibrary::load(path, &SURFACE)?;
                            let runtime = native.runtime(STATUSES)?;
                %s                let symbols = __ffi::Symbols::load(&native)?;
                            Ok(Library { symbols, %sruntime, _native: native })
                        }
                    }

                    /// Opens a run of the library on this thread, hands it to `f`, and drops
                    /// everything made in it once `f` has answered.
                    ///
                    /// # Errors
                    ///
                    /// [`AlreadyRunning`] where a run of this library is open on this thread already;
                    /// a run inside it is opened from it, with `scope`.
                    pub fn run<'lib, R>(
                        &'lib self,
                        f: impl for<'run> FnOnce(&mut Scope<'run, 'lib>) -> R,
                    ) -> Result<R, AlreadyRunning> {
                        souther_binding_runtime::run(self, f)
                    }
                }

                // SAFETY: `runtime` is made of the library `_native` loaded, and is never replaced.
                unsafe impl souther_binding_runtime::Loaded for Library {
                    fn runtime(&self) -> &souther_binding_runtime::Runtime {
                        &self.runtime
                    }
                }
                """.formatted(modules, numbers(manifest.statuses()), bytes(surface),
                words ? "/// What the library numbers the outcomes a reading comes to.\n"
                        + "const OUTCOMES: &[(&str, i32)] = &[" + numbers(manifest.outcomes()) + "];\n"
                        : "",
                words ? "    pub(crate) words: souther_binding_runtime::Words,\n" : "",
                words ? "                let words = souther_binding_runtime::Words::load(&native,"
                        + " OUTCOMES)?;\n" : "",
                words ? "words, " : "");
        file(List.of("src", "lib.rs"), rust);
    }

    /** The bytes of {@code surface} as a Rust array's elements, in order. */
    private static String bytes(SurfaceFingerprint surface) {
        StringBuilder written = new StringBuilder();
        for (byte each : surface.bytes()) {
            if (!written.isEmpty()) {
                written.append(", ");
            }
            written.append(String.format("0x%02x", each & 0xff));
        }
        return written.toString();
    }

    private static String numbers(Map<String, Integer> numbers) {
        return new TreeMap<>(numbers).entrySet().stream()
                .map(it -> "(\"" + it.getKey() + "\", " + it.getValue() + ")")
                .collect(Collectors.joining(", "));
    }

    /**
     * The table of every function the crate calls, and of nothing else: what is written is read for
     * each field it calls through, so a function asked for and never called (one way of the two a
     * union is carried through, say) is not looked up.
     *
     * @throws IllegalStateException where the crate calls through a field no function was asked for
     */
    private void ffi() throws IOException {
        java.util.regex.Matcher called = java.util.regex.Pattern.compile("symbols\\.([A-Za-z0-9_]+)")
                .matcher(modulesWritten());
        Set<String> calls = new LinkedHashSet<>();
        while (called.find()) {
            calls.add(called.group(1));
        }
        for (String name : calls) {
            if (!symbols.containsKey(name)) {
                throw new IllegalStateException("the crate calls " + name + ", which nothing asked"
                        + " the table for");
            }
        }
        StringBuilder fields = new StringBuilder();
        StringBuilder loads = new StringBuilder();
        for (Map.Entry<String, String> it : symbols.entrySet()) {
            if (!calls.contains(it.getKey())) {
                continue;
            }
            fields.append("    pub(crate) ").append(it.getKey()).append(": ").append(it.getValue())
                    .append(",\n");
            loads.append("                ").append(it.getKey()).append(": library.function(\"")
                    .append(it.getKey()).append("\")?,\n");
        }
        String rust = header() + """
                //! Every function of the library the binding calls, as the manifest says it is.

                use souther_binding_runtime as rt;

                pub(crate) struct Symbols {
                %s}

                impl Symbols {
                    /// Each function, looked up in `library`.
                    ///
                    /// # Safety
                    ///
                    /// `library` is the one the binding was generated from, and stays loaded for as
                    /// long as anything here is called.
                    pub(crate) unsafe fn load(%s: &rt::NativeLibrary) -> Result<Self, rt::LoadError> {
                %s    }
                }
                """.formatted(fields, loads.isEmpty() ? "_library" : "library", loads.isEmpty()
                ? "        Ok(Symbols {})\n"
                : """
                        // SAFETY: what the caller says; each is of the type the manifest says.
                        unsafe {
                            Ok(Symbols {
                %s            })
                        }
                """.formatted(loads));
        file(List.of("src", "__ffi.rs"), rust);
    }

    private void moduleFile(List<String> path, RustModule module) throws IOException {
        StringBuilder rust = new StringBuilder(header());
        rust.append("//! Module `").append(String.join(".", path.stream()
                .map(RustNames::fileName).toList())).append("` of the model.\n\n");
        if (module.items.indexOf("rt::") >= 0 || module.named.indexOf("rt::") >= 0) {
            rust.append("use souther_binding_runtime as rt;\n");
        }
        for (String child : module.children) {
            rust.append("pub mod ").append(child).append(";\n");
        }
        rust.append(module.items).append(module.named);
        List<String> file = new ArrayList<>(List.of("src"));
        path.forEach(it -> file.add(RustNames.fileName(it)));
        file.add("mod.rs");
        this.file(file, rust.toString());
    }

    private void cargo() throws IOException {
        String toml = """
                # Generated by souther-native-compiler from souther.json. Written again on every build.
                [package]
                name = "%s"
                version = "0.0.0"
                edition = "2024"
                rust-version = "%s"
                publish = false

                [dependencies]
                souther-binding-runtime = "%s"
                """.formatted(crate, RUST_VERSION, RUNTIME_VERSION);
        file(List.of("Cargo.toml"), toml);
    }

    private static String header() {
        return "// Generated by souther-native-compiler from souther.json. Written again on every"
                + " build.\n\n";
    }

    private void file(List<String> parts, String content) throws IOException {
        Path at = into;
        for (String part : parts) {
            at = at.resolve(part);
        }
        Files.createDirectories(at.getParent());
        Files.writeString(at, content, StandardCharsets.UTF_8);
    }
}
