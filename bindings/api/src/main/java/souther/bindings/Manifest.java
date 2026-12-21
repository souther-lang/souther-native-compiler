package souther.bindings;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a library offers a host and asks of one, as every host's generator is handed it: the model
 * of what the driver wrote beside the library, and not how it was written.
 *
 * <p>The command reads what the driver wrote, and is what knows how it is written and which
 * version of it this is; a generator is handed this and never the file, so what the file looks
 * like can change without a generator knowing.
 *
 * <p>Made only by {@link #of}, which holds it to what no part can hold alone; what it is made of
 * is plain records a generator takes apart as it needs. What the driver promises of a
 * manifest is held by the part that holds it, wherever that part is made: a function by the words
 * of the shapes said beside it ({@link Call}, {@link Construct}, {@link Read}), a module by saying
 * the functions for every list and every function value it hands across, each the way it crosses
 * ({@link Module}), and what constructing a behavior requires by being closed over the whole.
 *
 * <p>How a value crosses is what the driver decided and the manifest says ({@link Shape}); nothing
 * here works it out again from the model. The command pairs each value's type with the shape it
 * crosses in once, as it reads the manifest, and a generator is handed the pair as a
 * {@link ValueCrossing}, never a type beside a shape to pair its own way. Which word a type crosses
 * as is the driver's to choose, and a word it chooses later for a type is read the day it is
 * written; a shape no value of the type is taken apart into is refused. What a generator adds is
 * whether its own language has a way to hold what crosses, and a crossing it has none for is one
 * it does not bind.
 */
public final class Manifest {

    private final Map<String, Integer> statuses;
    private final Map<String, Integer> outcomes;
    private final List<CaseCrossing> cases;
    private final List<Module> modules;

    /**
     * What constructing a behavior requires is closed, as the driver holds a library's surface to
     * be: every behavior a construction requires is one a module here constructs or asks a host to
     * implement. A construction naming what nothing constructs would be found out by a host, at a
     * call, as something no binding can build.
     */
    private Manifest(Map<String, Integer> statuses, Map<String, Integer> outcomes,
                     List<CaseCrossing> cases, List<Module> modules) {
        this.statuses = Collections.unmodifiableMap(new LinkedHashMap<>(statuses));
        this.outcomes = Collections.unmodifiableMap(new LinkedHashMap<>(outcomes));
        this.cases = List.copyOf(cases);
        this.modules = List.copyOf(modules);
        // One way to make and read each case, and one for every case no declaration names of a
        // union that crosses, wherever the manifest says one does: a behavior's answer, what an
        // injection answers, a parameter, a field, a published value, a sum. Asked of every union
        // that crosses and not of where a generator happens to need one, so a manifest leaving one
        // out is refused here as incomplete rather than read by a generator as a union its
        // language has no way to hold.
        Set<Case> crossed = new HashSet<>();
        for (CaseCrossing crossing : this.cases) {
            if (!crossed.add(crossing.of())) {
                throw new IllegalArgumentException("it says twice how " + crossing.of()
                        + " is made and read");
            }
        }
        for (Module module : this.modules) {
            for (Case of : carriedIn(module)) {
                if (!crossed.contains(of)) {
                    throw new IllegalArgumentException("it says module `" + module.name()
                            + "` hands across " + of + ", and nothing of how a value of it is made"
                            + " or read");
                }
            }
        }
        Set<String> constructible = new HashSet<>();
        for (Module module : this.modules) {
            module.constructions().forEach(it -> constructible.add(module.name() + "." + it.name()));
            module.injections().forEach(it -> constructible.add(module.name() + "." + it.name()));
        }
        for (Module module : this.modules) {
            for (Construction construction : module.constructions()) {
                for (Required required : construction.requires()) {
                    if (!constructible.contains(required.key())) {
                        throw new IllegalArgumentException("it says " + module.name() + "."
                                + construction.name() + " requires " + required.key()
                                + ", which nothing in it constructs or asks a host to implement");
                    }
                }
            }
        }
    }

    /**
     * A library's model, of what the driver says of it.
     *
     * @param statuses every status a function answering one answers, by name
     * @param outcomes what a reading comes to, by name
     * @param cases    how a host makes and reads each case no declaration names
     * @param modules  what each module offers and asks
     * @throws IllegalArgumentException where what it says is not whole: a case a module hands
     *         across with nothing to make and read it through, or a construction requiring what
     *         nothing constructs
     */
    public static Manifest of(Map<String, Integer> statuses, Map<String, Integer> outcomes,
                              List<CaseCrossing> cases, List<Module> modules) {
        return new Manifest(statuses, outcomes, cases, modules);
    }

    /**
     * Every status a function answering one answers, by name: the one saying it answered, each
     * reason a computation ends without a value, and what a host's implementation brings about.
     */
    public Map<String, Integer> statuses() {
        return statuses;
    }

    /** What a reading comes to, by name. */
    public Map<String, Integer> outcomes() {
        return outcomes;
    }

    /**
     * How a host makes and reads a value of each case no declaration names, as a union holds one:
     * a property of the case, whatever union it stands in.
     */
    public List<CaseCrossing> cases() {
        return cases;
    }

    /**
     * How a value of {@code of} is made and read: said for every case of a union that crosses,
     * which a manifest is refused where it leaves out.
     *
     * @throws IllegalArgumentException where {@code of} is not a case a host makes or reads
     */
    public CaseCrossing crossing(Case of) {
        return cases.stream().filter(it -> it.of().equals(of)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException(of + " is not a case a host makes"
                        + " or reads through the runtime"));
    }

    /**
     * Every case no declaration names of each union that crosses in something {@code module}
     * reaches: each one a host hands over or is handed only through the runtime.
     */
    private static List<Case> carriedIn(Module module) {
        List<Case> carried = new ArrayList<>();
        for (ValueCrossing crossing : Module.crossed(module.behaviors(), module.injections(),
                module.values(), module.declarations())) {
            carried(crossing, carried);
        }
        return carried;
    }

    /**
     * Every case no declaration names of a union that crosses in {@code crossing} as one value,
     * into {@code carried}: where a union crosses as a {@code VALUE}, a value of such a case is made
     * and read through the runtime ({@link Manifest#cases}).
     */
    private static void carried(ValueCrossing crossing, List<Case> carried) {
        switch (crossing) {
            case ValueCrossing.Union it -> {
                if (it.word() == Word.VALUE) {
                    it.type().cases().stream().filter(c -> !(c instanceof Case.Declared))
                            .forEach(carried::add);
                }
            }
            case ValueCrossing.Primitive it -> { }
            case ValueCrossing.Handle it -> { }
            case ValueCrossing.Optional it -> carried(it.of(), carried);
            case ValueCrossing.Tuple it -> it.members().forEach(member -> carried(member, carried));
            case ValueCrossing.Listed it -> carried(it.element(), carried);
            case ValueCrossing.FunctionValue it -> {
                it.takes().forEach(taken -> carried(taken, carried));
                carried(it.answers(), carried);
            }
        }
    }

    /** What each module of the library offers a host. */
    public List<Module> modules() {
        return modules;
    }

    /**
     * What a word is on the machine, as the ABI generation records it: what a generator writes a
     * word's type from, so that no generator states a width of its own.
     */
    public enum Representation {
        /** Eight bits, read without a sign. */
        U8,
        /** Thirty-two bits, read without a sign. */
        U32,
        /** Thirty-two bits, read with a sign. */
        I32,
        /** Sixty-four bits, read with a sign. */
        I64,
        /** An address, as wide as the machine's. */
        ADDRESS
    }

    /** One word a host hands over or is handed, and what it is on the machine. */
    public enum Word {
        STATUS(Representation.U32), INT(Representation.I64), BOOL(Representation.U8),
        CASE(Representation.U32), OUTCOME(Representation.I32), COUNT(Representation.I64),
        SCOPE(Representation.I64), BYTES(Representation.ADDRESS), VALUE(Representation.ADDRESS),
        STRING(Representation.ADDRESS), DECIMAL(Representation.ADDRESS),
        DATE(Representation.ADDRESS), TIME(Representation.ADDRESS),
        DATETIME(Representation.ADDRESS), INSTANT(Representation.ADDRESS),
        DECODED(Representation.ADDRESS), ISSUE(Representation.ADDRESS),
        LIST(Representation.ADDRESS), REQUIREMENTS(Representation.ADDRESS),
        CAPABILITY(Representation.ADDRESS), USERDATA(Representation.ADDRESS),
        FUNCTION(Representation.ADDRESS);

        private final Representation representation;

        Word(Representation representation) {
            this.representation = representation;
        }

        /** What the word is on the machine. */
        public Representation representation() {
            return representation;
        }
    }

    /**
     * One parameter of a function: a word handed over, room the function writes one through, or as
     * many of a word as another parameter counts, which the function reads.
     */
    public record Parameter(Mode mode, Word word) {

        public enum Mode { GIVEN, ROOM, SLICE }

        public static Parameter given(Word word) {
            return new Parameter(Mode.GIVEN, word);
        }

        public static Parameter room(Word word) {
            return new Parameter(Mode.ROOM, word);
        }

        public static Parameter slice(Word word) {
            return new Parameter(Mode.SLICE, word);
        }
    }

    /** A function the library defines, by its symbol. */
    public record Function(String name, List<Parameter> takes, @Nullable Word answers) {

        public Function {
            takes = List.copyOf(takes);
        }

        /**
         * Refuses this unless it takes {@code first}, then each of {@code given} handed over, then
         * room for each of {@code rooms}, and answers {@code answers}: what the shapes said beside
         * it make of it.
         */
        private void takes(List<Parameter> first, List<Shape> given, List<Shape> rooms,
                   @Nullable Word answers) {
            takes(first, given, rooms, List.of(), answers);
        }

        /** As {@link #takes(List, List, List, Word)}, and then {@code last}. */
        private void takes(List<Parameter> first, List<Shape> given, List<Shape> rooms,
                   List<Parameter> last, @Nullable Word answers) {
            List<Parameter> expected = new ArrayList<>(first);
            Shape.words(given).forEach(word -> expected.add(Parameter.given(word)));
            Shape.words(rooms).forEach(word -> expected.add(Parameter.room(word)));
            expected.addAll(last);
            if (!expected.equals(takes) || answers != this.answers) {
                throw new IllegalArgumentException(name + " takes " + takes + " and answers "
                        + this.answers + ", where what is said beside it crosses as " + expected
                        + " answering " + answers);
            }
        }
    }

    /**
     * The shape a value crosses between a host and the library in, as the driver decided it: the
     * words it is handed over as, and what they are made of. Not a type of the model: a value of a
     * declared type and one of a union are both one {@code VALUE}, and a tuple is a
     * {@link Product} of its members. What the value is, is the {@link Type} said beside it.
     */
    public sealed interface Shape {

        /** The words a value crossing in this is handed over as, in order. */
        List<Word> words();

        /** The words of each of {@code shapes}, one after another. */
        static List<Word> words(List<Shape> shapes) {
            return shapes.stream().flatMap(it -> it.words().stream()).toList();
        }

        /**
         * One word that is the value itself: an {@code INT}, a {@code BOOL}, a {@code STRING}, a
         * {@code DECIMAL}, a {@code DATE}, a {@code TIME}, a {@code DATETIME}, an {@code INSTANT}
         * or a {@code VALUE}.
         */
        record Leaf(Word word) implements Shape {

            /** Every word a value is handed over whole as, which a manifest's leaf is read against. */
            public static final List<Word> WORDS =
                    List.of(Word.INT, Word.BOOL, Word.STRING, Word.DECIMAL, Word.DATE, Word.TIME,
                            Word.DATETIME, Word.INSTANT, Word.VALUE);

            public Leaf {
                if (!WORDS.contains(word)) {
                    throw new IllegalArgumentException(word + " is not a value handed over whole");
                }
            }

            @Override
            public List<Word> words() {
                return List.of(word);
            }
        }

        /**
         * An optional: a {@code BOOL} saying whether it holds a value, then the words of what it
         * holds, read and written only where it holds one.
         */
        record Option(Shape of) implements Shape {

            @Override
            public List<Word> words() {
                List<Word> words = new ArrayList<>(List.of(Word.BOOL));
                words.addAll(of.words());
                return List.copyOf(words);
            }
        }

        /** Each member's words, one member after another. */
        record Product(List<Shape> of) implements Shape {

            public Product {
                of = List.copyOf(of);
            }

            @Override
            public List<Word> words() {
                return Shape.words(of);
            }
        }

        /** One {@code LIST}, built and read through the {@link ListCrossing} for {@code element}. */
        record ListOf(Shape element) implements Shape {

            @Override
            public List<Word> words() {
                return List.of(Word.LIST);
            }
        }

        /** One {@code FUNCTION}, called and made through the {@link FunctionCrossing} for it. */
        record FunctionOf(Signature signature) implements Shape {

            @Override
            public List<Word> words() {
                return List.of(Word.FUNCTION);
            }
        }
    }

    /** What something takes and answers, as the shape each value crosses in. */
    public record Signature(List<Shape> takes, Shape answers) {

        public Signature {
            takes = List.copyOf(takes);
        }
    }

    /** What reaches a value, or why nothing does. */
    public sealed interface Reach<T> {

        /** What reaches it. */
        record Available<T>(T it) implements Reach<T> {
        }

        /** Nothing does: the model has the thing, and a host has no way to it. */
        record Unavailable<T>() implements Reach<T> {
        }

        /** What reaches it, or null where nothing does. */
        default @Nullable T available() {
            return this instanceof Available<T>(T it) ? it : null;
        }
    }

    /** A behavior's or a published value's call, and the shape each value it takes and answers crosses in. */
    /**
     * What a function takes and answers, each as the value it is crossing in the shape it crosses
     * in: what a behavior, a published value or a behavior a host implements is called with and
     * answers.
     */
    public record Crossings(List<ValueCrossing> takes, ValueCrossing answers) {

        public Crossings {
            takes = List.copyOf(takes);
        }

        /** The shapes the values cross in. */
        public Signature signature() {
            return new Signature(ValueCrossing.shapes(takes), answers.shape());
        }
    }

    /** A behavior's or a published value's call, and how each value it takes and answers crosses. */
    public record Call(Function function, Crossings crossings) {

        /**
         * Refuses this unless its function takes what it was constructed with first where
         * {@code constructed}, then what it takes, then room for what it answers, and answers a
         * status.
         */
        private void calls(boolean constructed) {
            Signature signature = crossings.signature();
            function.takes(constructed ? List.of(Parameter.given(Word.REQUIREMENTS)) : List.of(),
                    signature.takes(), List.of(signature.answers()), Word.STATUS);
        }
    }

    /**
     * A declared type's constructor, and how each field is handed over. It writes a reading, as a
     * decoder does: the value, or the issue of the clause the value does not hold.
     */
    public record Construct(Function function, List<ValueCrossing> takes) {

        public Construct {
            takes = List.copyOf(takes);
            function.takes(List.of(), ValueCrossing.shapes(takes), List.of(),
                    List.of(Parameter.room(Word.DECODED)), Word.STATUS);
        }
    }

    /** A field's reader, and how the field is handed over. */
    public record Read(Function function, ValueCrossing answers) {

        public Read {
            function.takes(List.of(Parameter.given(Word.VALUE)), List.of(),
                    List.of(answers.shape()), null);
        }
    }

    /**
     * What one module offers a host. It says one list for each shape an element crosses in, and
     * one function crossing for each shape a function value crosses in, since a list or a function
     * reached through two sets of functions is two things said of one; and it says one for every
     * list and function value anything here hands across, since one handed across with nothing to
     * build or call it through is one no host can reach.
     */
    public record Module(String name, List<Behavior> behaviors, List<Construction> constructions,
                         List<Injection> injections,
                         List<PublishedValue> values, List<Declaration> declarations,
                         List<ListCrossing> lists, List<FunctionCrossing> functions) {

        public Module {
            behaviors = List.copyOf(behaviors);
            constructions = List.copyOf(constructions);
            injections = List.copyOf(injections);
            values = List.copyOf(values);
            declarations = List.copyOf(declarations);
            lists = List.copyOf(lists);
            functions = List.copyOf(functions);
            Map<Shape, ListCrossing> listed = new LinkedHashMap<>();
            for (ListCrossing list : lists) {
                if (listed.put(list.element(), list) != null) {
                    throw new IllegalArgumentException("module `" + name + "` says two lists of "
                            + list.element());
                }
            }
            Map<Signature, FunctionCrossing> called = new LinkedHashMap<>();
            for (FunctionCrossing function : functions) {
                if (called.put(function.signature(), function) != null) {
                    throw new IllegalArgumentException("module `" + name + "` says two function"
                            + " crossings of " + function.signature());
                }
            }
            for (Crossing crossing : crossingsIn(behaviors, injections, values, declarations, lists,
                    functions)) {
                offered(name, crossing.shape(), crossing.way(), listed, called);
            }
        }

        /**
         * Refuses {@code shape}, crossing the way {@code way} says, where anything in it is a list
         * or a function value this module says nothing to reach that way through: a list a host
         * hands over with nothing to build it, one it is handed with nothing to read it, a function
         * value it is handed with nothing to call it, and one it hands over with nothing to make
         * it. What a function value takes crosses the other way from the value.
         */
        private static void offered(String module, Shape shape, Way way,
                                    Map<Shape, ListCrossing> lists,
                                    Map<Signature, FunctionCrossing> functions) {
            switch (shape) {
                case Shape.Leaf leaf -> { }
                case Shape.Option option -> offered(module, option.of(), way, lists, functions);
                case Shape.Product product -> product.of()
                        .forEach(member -> offered(module, member, way, lists, functions));
                case Shape.ListOf list -> {
                    ListCrossing crossing = lists.get(list.element());
                    boolean there = crossing != null && (way == Way.GIVEN
                            ? crossing.construct() != null : crossing.read() != null);
                    if (!there) {
                        throw new IllegalArgumentException("module `" + module + "` hands a list"
                                + " of " + list.element() + " across and says nothing to "
                                + (way == Way.GIVEN ? "build" : "read") + " one through");
                    }
                    offered(module, list.element(), way, lists, functions);
                }
                case Shape.FunctionOf function -> {
                    FunctionCrossing crossing = functions.get(function.signature());
                    boolean there = crossing != null && (way == Way.HANDED
                            ? crossing.call() != null : crossing.make() != null);
                    if (!there) {
                        throw new IllegalArgumentException("module `" + module + "` hands a"
                                + " function of " + function.signature() + " across and says"
                                + " nothing to " + (way == Way.HANDED ? "call" : "make")
                                + " one through");
                    }
                    function.signature().takes().forEach(
                            taken -> offered(module, taken, way.turned(), lists, functions));
                    offered(module, function.signature().answers(), way, lists, functions);
                }
            }
        }

        /**
         * Every value that crosses anywhere in a module made of these, as it crosses: what each
         * behavior, published value and behavior a host implements takes and answers, what each
         * constructor takes, and each field read.
         */
        private static List<ValueCrossing> crossed(List<Behavior> behaviors, List<Injection> injections,
                                                   List<PublishedValue> values,
                                                   List<Declaration> declarations) {
            List<ValueCrossing> crossed = new ArrayList<>();
            java.util.function.Consumer<Crossings> both = it -> {
                crossed.addAll(it.takes());
                crossed.add(it.answers());
            };
            behaviors.forEach(it -> {
                if (it.call().available() instanceof Call call) {
                    both.accept(call.crossings());
                }
            });
            injections.forEach(it -> both.accept(it.crossings()));
            values.forEach(it -> {
                if (it.read().available() instanceof Call call) {
                    both.accept(call.crossings());
                }
            });
            for (Declaration declaration : declarations) {
                if (Declaration.built(declaration) instanceof Construct construct) {
                    crossed.addAll(construct.takes());
                }
                for (Field field : declaration.fields()) {
                    if (field.read().available() instanceof Read read) {
                        crossed.add(read.answers());
                    }
                }
            }
            return crossed;
        }

        /** A shape said somewhere in a module, and the way a value crossing in it crosses there. */
        private record Crossing(Shape shape, Way way) {
        }

        /**
         * Every shape said anywhere in a module made of these, with the way it crosses there, which
         * is the way its words go: what a function takes is handed over by a host, and what it
         * writes through room is handed to one. A function a host writes is called the other way
         * round.
         */
        private static List<Crossing> crossingsIn(List<Behavior> behaviors,
                                                  List<Injection> injections,
                                                  List<PublishedValue> values,
                                                  List<Declaration> declarations,
                                                  List<ListCrossing> lists,
                                                  List<FunctionCrossing> functions) {
            List<Crossing> crossings = new ArrayList<>();
            java.util.function.BiConsumer<Signature, Way> signed = (signature, way) -> {
                signature.takes().forEach(it -> crossings.add(new Crossing(it, way)));
                crossings.add(new Crossing(signature.answers(), way.turned()));
            };
            behaviors.forEach(it -> {
                if (it.call().available() instanceof Call call) {
                    signed.accept(call.crossings().signature(), Way.GIVEN);
                }
            });
            injections.forEach(it -> signed.accept(it.crossings().signature(), Way.HANDED));
            values.forEach(it -> {
                if (it.read().available() instanceof Call call) {
                    signed.accept(call.crossings().signature(), Way.GIVEN);
                }
            });
            for (Declaration declaration : declarations) {
                if (Declaration.built(declaration) instanceof Construct construct) {
                    construct.takes().forEach(it -> crossings.add(new Crossing(it.shape(), Way.GIVEN)));
                }
                for (Field field : declaration.fields()) {
                    if (field.read().available() instanceof Read read) {
                        crossings.add(new Crossing(read.answers().shape(), Way.HANDED));
                    }
                }
            }
            for (ListCrossing list : lists) {
                if (list.construct() != null) {
                    crossings.add(new Crossing(list.element(), Way.GIVEN));
                }
                if (list.read() != null) {
                    crossings.add(new Crossing(list.element(), Way.HANDED));
                }
            }
            for (FunctionCrossing function : functions) {
                if (function.call() != null) {
                    signed.accept(function.signature(), Way.GIVEN);
                }
                if (function.make() != null) {
                    signed.accept(function.signature(), Way.HANDED);
                }
            }
            return crossings;
        }
    }

    /** Which way a value crosses: handed over by a host, or handed to one. */
    public enum Way {
        GIVEN, HANDED;

        /** The other way, which is the way what a function value takes crosses. */
        public Way turned() {
            return this == GIVEN ? HANDED : GIVEN;
        }
    }

    /**
     * What a list whose elements cross in the shape {@code element} is built through, where a host
     * hands one over, and read through, where it is handed one: a list of one declared type
     * through the same functions as a list of any other. Each function is of the shape a list of
     * that element is: {@code (count, a slice for each word an element crosses as, room for the list)
     * -> bool}, answering whether the count is one a list has, and
     * {@code (list) -> count} and {@code (list, index, room for each word) -> bool}. At least one
     * of the two is there.
     */
    public record ListCrossing(Shape element, @Nullable Function construct,
                               @Nullable ListRead read) {

        public ListCrossing {
            if (construct == null && read == null) {
                throw new IllegalArgumentException("a list of " + element + " is neither built nor"
                        + " read");
            }
            if (construct != null) {
                // The list written through room, and whether the count was one a list has.
                List<Parameter> built = new ArrayList<>(List.of(Parameter.given(Word.COUNT)));
                element.words().forEach(word -> built.add(Parameter.slice(word)));
                built.add(Parameter.room(Word.LIST));
                if (!built.equals(construct.takes()) || construct.answers() != Word.BOOL) {
                    throw new IllegalArgumentException("a list of " + element + " is built through "
                            + construct.name() + ", which takes " + construct.takes()
                            + " and answers " + construct.answers());
                }
            }
            if (read != null) {
                read.length().takes(List.of(Parameter.given(Word.LIST)), List.of(), List.of(),
                        Word.COUNT);
                read.at().takes(List.of(Parameter.given(Word.LIST), Parameter.given(Word.COUNT)),
                        List.of(), List.of(element), Word.BOOL);
            }
        }
    }

    /** What a host reads a list through: its length, and its element at an index. */
    public record ListRead(Function length, Function at) {
    }

    /**
     * What a function value crossing as {@code signature} is called through, where a host is
     * handed one, {@code (function, what it takes, room for its answer) -> status}; and what a host
     * makes one of its own through, where one is taken from a host. At least one of the two is
     * there.
     */
    public record FunctionCrossing(Signature signature, @Nullable Function call,
                                   @Nullable FunctionMaking make) {

        public FunctionCrossing {
            if (call == null && make == null) {
                throw new IllegalArgumentException("a function of " + signature + " is neither"
                        + " called nor made");
            }
            if (call != null) {
                call.takes(List.of(Parameter.given(Word.FUNCTION)), signature.takes(),
                        List.of(signature.answers()), Word.STATUS);
            }
            if (make != null) {
                make.implementation().answering(signature);
            }
        }
    }

    /**
     * What a host makes a function value of its own through: the {@code implementation} it writes,
     * handed what it was handed first where the value was made, then what the value was called
     * with, and room for its answer; and {@code implement}, which makes a value of an
     * implementation out of room a host laid out.
     */
    public record FunctionMaking(Implementation implementation, String implement) {
    }

    /** A published behavior, and what a host calls it through, or why nothing does. */
    public record Behavior(String name, Parameters parameters, Answer answers, Reach<Call> call) {

        /**
         * What a host calls it through takes what it was constructed with first, and each
         * parameter and the answer in a shape that fits its type. What tells an answer's cases
         * apart is there exactly where the behavior can be called: a host is handed the answer
         * only by the call, and one told nothing of which case it was handed could name the union
         * and not hold it.
         */
        public Behavior {
            if (call.available() instanceof Call it) {
                it.calls(true);
                agree(ValueCrossing.types(it.crossings().takes()), parameters.types(),
                        "what " + name + " takes");
                agree(it.crossings().answers().type(), answers.type(), "what " + name + " answers");
            }
            UnionAnswer union = answers.union();
            if (union != null && (union.which() != null) != (call.available() != null)) {
                throw new IllegalArgumentException("it says " + name + " is called "
                        + (call.available() == null ? "no way" : "by "
                        + call.available().function().name()) + " and its answer's case is told "
                        + (union.which() == null ? "no way" : "by " + union.which().name())
                        + ", where the one is there exactly where the other is");
            }
        }
    }

    /**
     * A behavior a host constructs the capabilities of what a call is made with out of, whether or
     * not it may call it by name: what constructing it requires injected, and what a host makes a
     * capability of it through where something may require it.
     */
    public record Construction(String name, List<Required> requires, @Nullable Function bind) {

        public Construction {
            requires = List.copyOf(requires);
        }
    }

    /** A behavior another requires injected, by its module and its name. */
    public record Required(String module, String name) {

        /** The module and the name joined the one way, which no two behaviors share. */
        public String key() {
            return module + "." + name;
        }
    }

    /**
     * What a behavior answers, and where that is a union no declaration names, what a host tells
     * its cases apart by.
     */
    public record Answer(Type type, @Nullable UnionAnswer union) {

        /** Said of every union no declaration names that a behavior answers, and of nothing else. */
        public Answer {
            if ((type instanceof Type.Union) != (union != null)) {
                throw new IllegalArgumentException("an answer of " + type + " says "
                        + (union == null ? "nothing of its cases" : "cases of a union it is not"));
            }
        }
    }

    /**
     * The cases a union a behavior answers descends to, a member that is a sum as its own cases,
     * and what says which of them a value is, in the order they are listed.
     */
    public record UnionAnswer(List<Case> cases, @Nullable Function which) {

        public UnionAnswer {
            cases = oneOrMore(cases, "a union answer");
            if (which != null) {
                which.takes(List.of(Parameter.given(Word.VALUE)), List.of(), List.of(), Word.CASE);
            }
        }
    }

    /**
     * {@code cases}, owned, where there is one: every set of alternatives a manifest names has a
     * case in it, and a binding telling a value apart by which of none it is would have nothing to
     * make of it.
     */
    /** Refuses {@code crossing} as {@code of} unless it is what the model says it is. */
    private static void agree(Object crossing, Object said, String of) {
        if (!crossing.equals(said)) {
            throw new IllegalArgumentException(of + " crosses as " + crossing + ", and is " + said);
        }
    }

    private static <C extends Case> List<C> oneOrMore(List<C> cases, String of) {
        if (cases.isEmpty()) {
            throw new IllegalArgumentException(of + " with no case in it");
        }
        return List.copyOf(cases);
    }

    /** What a behavior takes: named as its declaration names them, or in order for a composition. */
    public sealed interface Parameters {

        /** Each type a behavior takes, in order, with or without the name it is declared under. */
        List<Type> types();

        record Named(List<NamedParameter> parameters) implements Parameters {

            public Named {
                parameters = List.copyOf(parameters);
            }

            @Override
            public List<Type> types() {
                return parameters.stream().map(NamedParameter::type).toList();
            }
        }

        record Positional(List<Type> types) implements Parameters {

            public Positional {
                types = List.copyOf(types);
            }
        }
    }

    public record NamedParameter(String name, Type type) {
    }

    /**
     * A behavior a host implements, the shape each value it takes and answers crosses in, and what
     * a host makes a capability of an implementation of its own through: {@code (room for a
     * capability, room for a souther_hosted, the implementation, what it is handed first)}. Its
     * rows, in the order they are written, are what an implementation is held to.
     */
    public record Injection(String name, List<NamedParameter> parameters, Type answers,
                            Crossings crossings, Implementation implementation, String implement,
                            List<Example> examples) {

        public Injection {
            parameters = List.copyOf(parameters);
            examples = List.copyOf(examples);
            implementation.answering(crossings.signature());
            agree(ValueCrossing.types(crossings.takes()),
                    parameters.stream().map(NamedParameter::type).toList(),
                    "what " + name + " takes");
            agree(crossings.answers().type(), answers, "what " + name + " answers");
        }
    }

    /**
     * One row of a behavior a host implements: where it stands among the behavior's rows, which is
     * what its function is spelt under and not a key, what it names itself, and what a host does
     * with it.
     */
    public record Example(int at, RowIdentity identity, Row row) {
    }

    /** What a row names itself: the name it was written with, or which row it is, from one. */
    public sealed interface RowIdentity {

        /** What a report calls the row. */
        String shown();

        record Named(String name) implements RowIdentity {

            @Override
            public String shown() {
                return name;
            }
        }

        record Unnamed(int ordinal) implements RowIdentity {

            @Override
            public String shown() {
                return "row " + ordinal;
            }
        }
    }

    /**
     * What a host does with one row. Three kinds and not one with parts that may be missing, so that
     * a row whose answer is owed has no verdict to read and a row with nothing to run cannot be run.
     */
    public sealed interface Row {

        /**
         * The row states an answer: run through {@code (capabilities, room for whether the answer
         * keeps the row, room for the answer in external form) -> status}, or, where the library
         * cannot hold an answer to what the row states, nothing.
         */
        record Asserted(Reach<Function> run) implements Row {

            public Asserted {
                if (run.available() instanceof Function function) {
                    function.takes(List.of(Parameter.given(Word.REQUIREMENTS)), List.of(),
                            List.of(), List.of(Parameter.room(Word.BOOL),
                                    Parameter.room(Word.STRING)), Word.STATUS);
                }
            }
        }

        /**
         * The row's answer is owed: run through {@code (capabilities, room for the answer in
         * external form) -> status}, which says nothing of whether the answer keeps the row, since
         * the row states nothing it could keep.
         */
        record Owed(Function run) implements Row {

            public Owed {
                run.takes(List.of(Parameter.given(Word.REQUIREMENTS)), List.of(), List.of(),
                        List.of(Parameter.room(Word.STRING)), Word.STATUS);
            }
        }

        /** The compile could not read the row, so there is nothing to run; why, as it says it. */
        record Unreproducible(String why) implements Row {
        }
    }

    /** The C type of the function a host implements a behavior or a function value as. */
    public record Implementation(String type, List<Parameter> takes, Word answers) {

        public Implementation {
            takes = List.copyOf(takes);
        }

        /**
         * Refuses this unless it takes what it was handed first where it was laid out, then what
         * {@code signature} takes, then room for what it answers, and answers a status.
         */
        private void answering(Signature signature) {
            new Function(type, takes, answers).takes(List.of(Parameter.given(Word.USERDATA)),
                    signature.takes(), List.of(signature.answers()), Word.STATUS);
        }
    }

    /** A published value, and what a host reads it through, or why nothing does. */
    public record PublishedValue(String name, Type type, Reach<Call> read) {

        public PublishedValue {
            if (read.available() instanceof Call call) {
                call.calls(false);
                if (!call.crossings().takes().isEmpty()) {
                    throw new IllegalArgumentException("the value " + name + " is read by a"
                            + " function taking " + call.crossings().signature().takes());
                }
                agree(call.crossings().answers().type(), type, "the value " + name);
            }
        }
    }

    /** A published type, with what a host reaches it through. */
    public sealed interface Declaration {

        String name();

        /** Its fields, in order. A unit and a sum have none. */
        List<Field> fields();

        /**
         * What builds a value of it, where something does: a product, a newtype and a unit say
         * whether and why not, and a sum is never built.
         */
        static @Nullable Construct built(Declaration declaration) {
            return switch (declaration) {
                case Product it -> it.construct().available();
                case Newtype it -> it.construct().available();
                case Unit it -> it.construct().available();
                case Sum it -> null;
            };
        }

        /** Reads a value of it out of text in its external form. */
        @Nullable Function decode();

        /**
         * Reads a value of it out of a value of a host's own, as the host's Raoh observed it and
         * wrote it in the host value form the ABI generation records ({@code HOST_VALUE_FORM}):
         * each place the kind Raoh observed, and nothing the host decided from it.
         */
        @Nullable Function decodeHost();

        @Nullable Function encode();

        /** Refuses a constructor that takes other than the fields it builds, in order. */
        private static void constructs(String name, List<Field> fields, Reach<Construct> construct) {
            if (construct.available() instanceof Construct it) {
                agree(ValueCrossing.types(it.takes()), fields.stream().map(Field::type).toList(),
                        "what constructs " + name);
            }
        }

        record Product(String name, List<Field> fields, Reach<Construct> construct,
                       @Nullable Function decode, @Nullable Function decodeHost,
                       @Nullable Function encode) implements Declaration {

            public Product {
                fields = List.copyOf(fields);
                constructs(name, fields, construct);
            }
        }

        record Newtype(String name, Field field, Reach<Construct> construct,
                       @Nullable Function decode, @Nullable Function decodeHost,
                       @Nullable Function encode) implements Declaration {

            public Newtype {
                constructs(name, List.of(field), construct);
            }

            @Override
            public List<Field> fields() {
                return List.of(field);
            }
        }

        record Unit(String name, Reach<Construct> construct, @Nullable Function decode,
                    @Nullable Function decodeHost, @Nullable Function encode)
                implements Declaration {

            public Unit {
                constructs(name, List.of(), construct);
            }

            @Override
            public List<Field> fields() {
                return List.of();
            }
        }

        /**
         * A sum, and the cases {@code which} counts, where a host can be handed each of them. Every
         * case of a sum is a declaration, as the language says, so none is carried by the runtime.
         */
        record Sum(String name, List<Case.Declared> cases, @Nullable Function which,
                   @Nullable Function decode, @Nullable Function decodeHost,
                   @Nullable Function encode) implements Declaration {

            public Sum {
                cases = oneOrMore(cases, "sum `" + name + "`");
                if (which != null) {
                    which.takes(List.of(Parameter.given(Word.VALUE)), List.of(), List.of(),
                            Word.CASE);
                }
            }

            @Override
            public List<Field> fields() {
                return List.of();
            }
        }

    }

    /** A field, and what a host reads it through, or why nothing does. */
    public record Field(String name, Type type, Reach<Read> read) {

        public Field {
            if (read.available() instanceof Read it) {
                agree(it.answers().type(), type, "the field " + name);
            }
        }
    }

    /**
     * A primitive the language has, closed: a generator switches over every one, so a primitive
     * the language gains is a generator that stops compiling rather than one that quietly binds
     * nothing for it.
     */
    public enum Primitive {
        INT("Int"), STRING("String"), BOOL("Bool"), DECIMAL("Decimal"), RATIONAL("Rational"),
        DATE("Date"), TIME("Time"), DATETIME("DateTime"), INSTANT("Instant");

        private final String spelt;

        Primitive(String spelt) {
            this.spelt = spelt;
        }

        /** Its name as the language spells it. */
        public String spelt() {
            return spelt;
        }
    }

    /** A type as the model says it, every one it has. */
    public sealed interface Type {

        record Primitive(Manifest.Primitive primitive) implements Type {
        }

        record Declared(String module, String name) implements Type {
        }

        record Union(List<Case> cases) implements Type {

            public Union {
                cases = oneOrMore(cases, "a union");
            }
        }

        record Option(Type of) implements Type {
        }

        record Tuple(List<Type> of) implements Type {

            public Tuple {
                of = List.copyOf(of);
            }
        }

        record Function(List<Type> takes, Type answers) implements Type {

            public Function {
                takes = List.copyOf(takes);
            }
        }

        record ListOf(Type of) implements Type {
        }

        record SetOf(Type of) implements Type {
        }

        record MapOf(Type key, Type value) implements Type {
        }

        /**
         * What the elements of the list a value of {@code type} crosses as are, where it crosses as
         * one: a list's, a set's members, and a map's entries, each the tuple of its key and its
         * value. A set and a map cross to a host as the list of what they hold, which the library
         * makes one of again where it is handed one, once each and the later pair's value; the
         * order the list is in is no order the language says anything of. Null for any other type.
         */
        static @Nullable Type listed(Type type) {
            return switch (type) {
                case ListOf it -> it.of();
                case SetOf it -> it.of();
                case MapOf it -> new Tuple(List.of(it.key(), it.value()));
                default -> null;
            };
        }

        /** What has no value. */
        record Nothing() implements Type {
        }

        /** What does not answer. */
        record Never() implements Type {
        }
    }

    /** One case of a sum or of a union. */
    public sealed interface Case {

        /** A declared type, whose value is the case's value as it is. */
        record Declared(String module, String name) implements Case {
        }

        /** A primitive, carried: made and read through {@link Manifest#cases}. */
        record Primitive(Manifest.Primitive primitive) implements Case {
        }

        /** A case the language gives, which holds nothing: made through {@link Manifest#cases}. */
        record Language(String name) implements Case {
        }
    }

    /**
     * How a host makes a value of a case no declaration names and reads what it holds: {@code make}
     * takes what the case holds, where it holds something, and answers the value; {@code read}
     * takes a value that says it is the case and answers what it holds. A primitive holds itself
     * and a case the language gives nothing, so one has a {@code read} and the other none.
     */
    public record CaseCrossing(Case of, Function make, @Nullable Function read) {

        public CaseCrossing {
            if (of instanceof Case.Declared) {
                throw new IllegalArgumentException(of + " is a declared type, which a host holds as"
                        + " it is and makes through its own constructor");
            }
            if ((of instanceof Case.Primitive) != (read != null)) {
                throw new IllegalArgumentException(of + " is read " + (read == null ? "no way" : "by "
                        + read.name()) + ", where a primitive holds itself and a case the language"
                        + " gives nothing");
            }
            // Read by writing what the value holds through room and answering whether the value is
            // this case, which is read off the value.
            if (make.answers() != Word.VALUE || (read != null && (read.takes().size() != 2
                    || !read.takes().getFirst().equals(Parameter.given(Word.VALUE))
                    || read.takes().get(1).mode() != Parameter.Mode.ROOM
                    || read.answers() != Word.BOOL
                    || !make.takes().equals(List.of(Parameter.given(read.takes().get(1).word())))))
                    || (read == null && !make.takes().isEmpty())) {
                throw new IllegalArgumentException(of + " is made by " + make + " and read by " + read
                        + ", which are not one value and what it holds, both ways");
            }
        }

        /** The word what a value of this case holds is handed over as, where it holds one. */
        public @Nullable Word holds() {
            return read == null ? null : read.takes().get(1).word();
        }
    }
}
