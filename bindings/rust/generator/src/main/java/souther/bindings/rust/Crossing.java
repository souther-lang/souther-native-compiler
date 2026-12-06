package souther.bindings.rust;

import org.jspecify.annotations.Nullable;
import souther.bindings.Manifest;
import souther.bindings.Manifest.ListCrossing;
import souther.bindings.Manifest.Shape;
import souther.bindings.Manifest.Word;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * How a value of one model type crosses between Rust and the library: the shape the manifest says
 * it crosses in ({@link Shape}), which says the words it is handed over as, and on it the Rust types
 * a value of it is and the Rust that turns one into the other.
 *
 * <p>The shape is the library's decision, read off the manifest; what is decided here is only how
 * Rust holds what crosses in it. Every value has two Rust types: the one it is {@link #owned} as,
 * which is what the library hands Rust, and the one it is taken as where Rust hands one over, its
 * {@link #view}, which borrows what it can ({@code &str} for a {@code String}, a slice for a list).
 * Every view is {@code Copy}, so what hands one over can read it as often as it has words to write.
 *
 * <p>What is written here is held to three rules, so that what the crate is made of is Rust a lint
 * has nothing to say about:
 *
 * <ul>
 *   <li>{@link #given} is handed a place expression of the view and writes one expression for each
 *       word, which may name {@code run} (the run the value is handed over in), {@code library}
 *       (what it is a run of) and {@code ?}, in a function answering what a {@code Failure}
 *       becomes. A value of a declared type and a function value are handed over only through
 *       what checks the runtime that made them is {@code run}'s ({@code __word}).
 *   <li>{@link #of} is handed an identifier for each word and writes one expression standing on
 *       its own: {@code unsafe} around exactly what of it reads what the library answered, and
 *       never around what another crossing wrote, so no block is inside another.
 *   <li>{@link #viewOf} is handed an identifier of a reference to the owned value.
 * </ul>
 */
sealed interface Crossing {

    /** How the value crosses, as the manifest says. */
    Shape shape();

    /** The lifetime of the run a value is good for, as a signature of the crate writes it. */
    String RUN = "'run";

    /**
     * The type Rust is handed a value of this as, and keeps, good for the run {@code run} names:
     * a lifetime, written where the type holds a value of the run and nowhere else.
     */
    String owned(String run);

    /** The type Rust is handed a value of this as, and keeps, good for {@link #RUN}. */
    default String owned() {
        return owned(RUN);
    }

    /** The type Rust hands a value of this over as. */
    String view();

    /** The words it is handed over as, in order. */
    default List<Word> words() {
        return shape().words();
    }

    /** The expressions handing {@code value}, a place of {@link #view}, over, one for each word. */
    List<String> given(String value);

    /** The expression of this crossing's {@link #owned} value made of {@code words}, identifiers. */
    String of(List<String> words);

    /** The expression of {@link #view} of {@code owned}, an identifier of {@code &owned()}. */
    String viewOf(String owned);

    /**
     * Writes each type the generator names for this that is not written yet. Asked of what
     * something the binding writes holds, before it is written.
     */
    default void write() {
    }

    /** What Rust calls one word, as it stands in a function's parameters and in room. */
    static String word(Word word) {
        // A number is the type its representation is, as the ABI records it; an address is named
        // for what it is the address of.
        String number = switch (word.representation()) {
            case U8 -> "u8";
            case U32 -> "u32";
            case I32 -> "i32";
            case I64 -> "i64";
            case ADDRESS -> null;
        };
        if (number != null) {
            return number;
        }
        return switch (word) {
            case STATUS, INT, COUNT, SCOPE, BOOL, CASE, OUTCOME ->
                    throw new IllegalStateException(word + " is a number");
            case BYTES -> "*const u8";
            case VALUE, STRING, DECIMAL, DATE, TIME, DATETIME, INSTANT, DECODED, ISSUE, LIST,
                 FUNCTION -> "__rt::Word";
            case REQUIREMENTS -> "*const *const __rt::Capability";
            case CAPABILITY -> "__rt::Capability";
            case USERDATA -> "*mut std::ffi::c_void";
        };
    }

    /**
     * What room for {@code word} starts as, before the library writes it: a word it writes only
     * where there is something to write, so what an optional holding nothing leaves is this.
     */
    static String nothing(Word word) {
        return switch (word) {
            case INT, COUNT, SCOPE, STATUS, CASE, OUTCOME, BOOL -> "0";
            case BYTES, VALUE, STRING, DECIMAL, DATE, TIME, DATETIME, INSTANT, DECODED, ISSUE,
                 LIST, FUNCTION, REQUIREMENTS -> "std::ptr::null()";
            case USERDATA -> "std::ptr::null_mut()";
            case CAPABILITY -> throw new IllegalArgumentException("a capability is no room of a value");
        };
    }

    /**
     * {@code let name = expression;}, or nothing where the expression is the name itself: what is
     * written binds only what it changes, since a binding that changes nothing is one a lint
     * refuses and a reader reads twice.
     */
    static String let(String name, String expression) {
        return expression.equals(name) ? "" : "let " + name + " = " + expression + ";";
    }

    /**
     * One word of the library's that is the value itself: a primitive, or a value of a declared
     * type as the handle generated for it. Held the same way both ways.
     *
     * @param type  Rust's type of it, and for a handle its path as {@code crate::m::Name}
     * @param reads what notes the runtime's words read where a value of it is made or read
     */
    record Whole(Shape.Leaf shape, Kind kind, String type, Reads reads) implements Crossing {

        enum Kind { INT, BOOL, STRING, DECIMAL, DATE, TIME, DATETIME, INSTANT, HANDLE }

        public Whole {
            Word is = switch (kind) {
                case INT -> Word.INT;
                case BOOL -> Word.BOOL;
                case STRING -> Word.STRING;
                case DECIMAL -> Word.DECIMAL;
                case DATE -> Word.DATE;
                case TIME -> Word.TIME;
                case DATETIME -> Word.DATETIME;
                case INSTANT -> Word.INSTANT;
                case HANDLE -> Word.VALUE;
            };
            if (shape.word() != is) {
                throw new IllegalArgumentException("a " + kind + " is not held as " + shape);
            }
        }

        /**
         * A value of the primitive {@code name} crossing as {@code word}, as Rust's own type for it
         * or the runtime's, or null where this binding has no way to hold that pair. Both are
         * asked, the name and the word, as the PHP binding asks them.
         */
        static @Nullable Whole primitive(Manifest.Primitive primitive, Word word, Reads reads) {
            Kind kind = switch (primitive) {
                case INT -> word == Word.INT ? Kind.INT : null;
                case BOOL -> word == Word.BOOL ? Kind.BOOL : null;
                case STRING -> word == Word.STRING ? Kind.STRING : null;
                case DECIMAL -> word == Word.DECIMAL ? Kind.DECIMAL : null;
                // Each of the four as the runtime's type for it, held as the numbers it means and
                // handed over as those numbers.
                case DATE -> word == Word.DATE ? Kind.DATE : null;
                case TIME -> word == Word.TIME ? Kind.TIME : null;
                case DATETIME -> word == Word.DATETIME ? Kind.DATETIME : null;
                case INSTANT -> word == Word.INSTANT ? Kind.INSTANT : null;
                // Held by objects and never handed to a host.
                case RATIONAL -> null;
            };
            if (kind == null) {
                return null;
            }
            String type = switch (kind) {
                case INT -> "i64";
                case BOOL -> "bool";
                case STRING -> "String";
                case DECIMAL -> "__rt::Decimal";
                case DATE -> "__rt::Date";
                case TIME -> "__rt::Time";
                case DATETIME -> "__rt::DateTime";
                case INSTANT -> "__rt::Instant";
                case HANDLE -> throw new IllegalStateException("a primitive is no handle");
            };
            return new Whole(new Shape.Leaf(word), kind, type, reads);
        }

        /** A value of a declared type, as the handle generated for it. */
        static Whole handle(String type, Reads reads) {
            return new Whole(new Shape.Leaf(Word.VALUE), Kind.HANDLE, type, reads);
        }

        @Override
        public String owned(String run) {
            return kind == Kind.HANDLE ? type + "<" + run + ">" : type;
        }

        @Override
        public String view() {
            return switch (kind) {
                case INT, BOOL, DATE, TIME, DATETIME, INSTANT -> type;
                case STRING -> "&str";
                case DECIMAL -> "&__rt::Decimal";
                case HANDLE -> owned();
            };
        }

        @Override
        public List<String> given(String value) {
            return List.of(switch (kind) {
                case INT -> value;
                case BOOL -> "u8::from(" + value + ")";
                case STRING -> reads.words() + ".string(run, " + value + ")?";
                // The unscaled digits never go through String admission (souther-native-compiler#109):
                // an integer's text is never the value's written form, so it is not fallible on a
                // String's own capacity.
                case DECIMAL -> reads.words() + ".decimal(run, " + value + ")?";
                case DATE -> reads.words() + ".date(run, " + value + ")?";
                case TIME -> reads.words() + ".time(run, " + value + ")?";
                case DATETIME -> reads.words() + ".date_time(run, " + value + ")?";
                case INSTANT -> reads.words() + ".instant(run, " + value + ")?";
                case HANDLE -> type + "::__word(" + value + ", run)?";
            });
        }

        @Override
        public String of(List<String> words) {
            String word = words.getFirst();
            return switch (kind) {
                case INT -> word;
                case BOOL -> word + " != 0";
                case STRING -> "unsafe { " + reads.words() + ".text(" + word + ") }";
                case DECIMAL -> "unsafe { " + reads.words() + ".amount(" + word + ") }";
                case DATE -> "unsafe { " + reads.words() + ".date_of(" + word + ") }";
                case TIME -> "unsafe { " + reads.words() + ".time_of(" + word + ") }";
                case DATETIME -> "unsafe { " + reads.words() + ".date_time_of(" + word + ") }";
                case INSTANT -> "unsafe { " + reads.words() + ".instant_of(" + word + ") }";
                case HANDLE -> "unsafe { " + type + "::__held(library, " + word + ") }";
            };
        }

        @Override
        public String viewOf(String owned) {
            return switch (kind) {
                case INT, BOOL, DATE, TIME, DATETIME, INSTANT, HANDLE -> "*" + owned;
                case STRING -> owned + ".as_str()";
                case DECIMAL -> owned;
            };
        }

    }

    /** An optional: {@code Option} of what it holds, both ways. */
    record Optional(Crossing of) implements Crossing {

        @Override
        public Shape shape() {
            return new Shape.Option(of.shape());
        }

        @Override
        public void write() {
            of.write();
        }

        @Override
        public String owned(String run) {
            return "Option<" + of.owned(run) + ">";
        }

        @Override
        public String view() {
            return "Option<" + of.view() + ">";
        }

        @Override
        public List<String> given(String value) {
            List<String> words = new ArrayList<>(List.of("u8::from(" + value + ".is_some())"));
            List<String> inner = of.given("held");
            List<Word> innerWords = of.words();
            for (int at = 0; at < inner.size(); at++) {
                // What an optional holding nothing leaves is the word's default where the word is
                // what it holds as it is.
                words.add(inner.get(at).equals("held") && Crossing.nothing(innerWords.get(at))
                        .equals("0") ? value + ".unwrap_or_default()"
                        : "match " + value + " { Some(held) => " + inner.get(at) + ", None => "
                        + Crossing.nothing(innerWords.get(at)) + " }");
            }
            return words;
        }

        @Override
        public String of(List<String> words) {
            return "if " + words.getFirst() + " != 0 { Some(" + of.of(words.subList(1, words.size()))
                    + ") } else { None }";
        }

        /**
         * The view of what it holds, written the way Rust writes each: an optional of a {@code Copy}
         * view is one itself, one of a reference is {@code as_ref}, one of text {@code as_deref}.
         */
        @Override
        public String viewOf(String owned) {
            String inner = of.viewOf("held");
            return switch (inner) {
                case "*held" -> "*" + owned;
                case "held" -> owned + ".as_ref()";
                case "held.as_str()" -> owned + ".as_deref()";
                default -> owned + ".as_ref().map(|held| " + inner + ")";
            };
        }

    }

    /** A tuple, as a Rust tuple of its members. */
    record Tuple(List<Crossing> members) implements Crossing {

        public Tuple {
            members = List.copyOf(members);
        }

        @Override
        public Shape shape() {
            return new Shape.Product(members.stream().map(Crossing::shape).toList());
        }

        @Override
        public void write() {
            members.forEach(Crossing::write);
        }

        @Override
        public String owned(String run) {
            return tuple(members.stream().map(it -> it.owned(run)).toList());
        }

        @Override
        public String view() {
            return tuple(members.stream().map(Crossing::view).toList());
        }

        @Override
        public List<String> given(String value) {
            List<String> words = new ArrayList<>();
            for (int at = 0; at < members.size(); at++) {
                words.addAll(members.get(at).given(value + "." + at));
            }
            return words;
        }

        @Override
        public String of(List<String> words) {
            List<String> made = new ArrayList<>();
            int at = 0;
            for (Crossing member : members) {
                int wide = member.words().size();
                made.add(member.of(words.subList(at, at + wide)));
                at += wide;
            }
            return tuple(made);
        }

        /** Each member opened out of the reference by a pattern, as a reference of its own. */
        @Override
        public String viewOf(String owned) {
            List<String> names = IntStream.range(0, members.size()).mapToObj(at -> "member" + at)
                    .toList();
            return "{ let " + tuple(names) + " = " + owned + "; " + tuple(IntStream
                    .range(0, members.size()).mapToObj(at -> members.get(at).viewOf(names.get(at)))
                    .toList()) + " }";
        }


        /** A Rust tuple of {@code of}: a one-member tuple keeps its comma. */
        private static String tuple(List<String> of) {
            return of.size() == 1 ? "(" + of.getFirst() + ",)" : "(" + String.join(", ", of) + ")";
        }
    }

    /**
     * A list: handed over as a slice of what its element is owned as, and handed to Rust as a
     * {@code Vec} of it, built and read through the functions the manifest names for a list of its
     * element's shape.
     *
     * @param construct the field of the symbol table building one, or null where nothing does
     * @param length    the field reading how many elements one holds, or null where nothing does
     * @param at        the field reading one element, or null where nothing does
     * @param reads     what notes each of them called where the call is written
     */
    record Listed(Crossing element, ListCrossing crossing, @Nullable String construct,
                  @Nullable String length, @Nullable String at, Reads reads) implements Crossing {

        public Listed {
            if (!crossing.element().equals(element.shape())) {
                throw new IllegalArgumentException("a list of " + element.shape() + " is not reached"
                        + " through the functions of a list of " + crossing.element());
            }
        }

        @Override
        public Shape shape() {
            return new Shape.ListOf(element.shape());
        }

        @Override
        public void write() {
            element.write();
        }

        @Override
        public String owned(String run) {
            return "Vec<" + element.owned(run) + ">";
        }

        @Override
        public String view() {
            return "&[" + element.owned() + "]";
        }

        /**
         * The list, built of a column of each word its element crosses as, every element's at its
         * index. The columns are read for the length of the call and not kept.
         */
        @Override
        public List<String> given(String value) {
            Objects.requireNonNull(construct, "a list handed over is built by something");
            List<Word> words = element.words();
            StringBuilder block = new StringBuilder("{ let elements = ").append(value).append(";");
            for (int column = 0; column < words.size(); column++) {
                block.append(" let mut column").append(column).append(": Vec<")
                        .append(Crossing.word(words.get(column)))
                        .append("> = Vec::with_capacity(elements.len());");
            }
            block.append(" for element in elements { ")
                    .append(Crossing.let("element", element.viewOf("element")));
            List<String> handed = element.given("element");
            for (int column = 0; column < handed.size(); column++) {
                block.append(" column").append(column).append(".push(").append(handed.get(column))
                        .append(");");
            }
            block.append(" } let count = i64::try_from(elements.len()).expect(\"a list's length is a"
                    + " 64-bit count\"); let mut list = std::ptr::null(); let made = unsafe {"
                    + " (").append(reads.call(construct)).append(")(count");
            for (int column = 0; column < words.size(); column++) {
                block.append(", column").append(column).append(".as_ptr()");
            }
            block.append(", &mut list) }; __rt::made(made, list)? }");
            return List.of(block.toString());
        }

        /** Each element read into room of its own, in order. */
        @Override
        public String of(List<String> words) {
            Objects.requireNonNull(at, "a list handed over is read by something");
            List<Word> rooms = element.words();
            StringBuilder block = new StringBuilder("{ let list = ").append(words.getFirst())
                    .append("; let count = unsafe { (").append(reads.call(Objects.requireNonNull(length)))
                    .append(")(list) }; let mut elements = Vec::with_capacity(usize::try_from(count)"
                            + ".expect(\"a list's length is never below nought\")); for index in"
                            + " 0..count {");
            List<String> held = new ArrayList<>();
            for (int room = 0; room < rooms.size(); room++) {
                block.append(" let mut room").append(room).append(": ")
                        .append(Crossing.word(rooms.get(room))).append(" = ")
                        .append(Crossing.nothing(rooms.get(room))).append(";");
                held.add("room" + room);
            }
            block.append(" let inside = unsafe { (").append(reads.call(at)).append(")(list, index");
            for (String room : held) {
                block.append(", &mut ").append(room);
            }
            block.append(") }; assert!(inside != 0, \"the library answers every element of a list"
                    + " below its length\"); elements.push(").append(element.of(held))
                    .append("); } elements }");
            return block.toString();
        }

        @Override
        public String viewOf(String owned) {
            return owned + ".as_slice()";
        }

    }

    /**
     * A value of a union no declaration names, as the enum generated for it: a variant for each of
     * its members, a declared one holding its handle and a primitive Rust's own value. Handed over as
     * a reference to one, since a member may be one Rust owns; handed to Rust only where the library
     * says which case it is, which a behavior's answer does ({@code told}).
     *
     * @param path    the enum, as {@code crate::m::Name}
     * @param members each member, in the order the union names them
     * @param told    how each case the library counts is made, in its order, and what counts it;
     *                null where the library says nothing of which case a value is
     * @param reads   what notes each function of the table called where the call is written
     */
    record OneOf(String path, List<Member> members, @Nullable Told told, Written written,
                 Reads reads) implements Crossing {

        @Override
        public void write() {
            written.now();
        }

        /** Whether a value of the union holds one of the run: where a member is a declared type's. */
        boolean borrows() {
            return borrows(members);
        }

        /** Whether a union of {@code members} holds a value of the run. */
        static boolean borrows(List<Member> members) {
            return members.stream().anyMatch(it -> it.whole().kind() == Whole.Kind.HANDLE);
        }

        /**
         * One member: the variant it is, how Rust holds its value, and where it is a primitive, the
         * fields of the symbol table carrying a value of it into the union and reading it back out.
         */
        record Member(String variant, Whole whole, @Nullable String make, @Nullable String read) {
        }

        /**
         * What the library says a value is: {@code which} counts the cases the union descends to,
         * and each is made as the member it is, or the member sum it is a case of.
         */
        record Told(String which, List<Arm> arms) {
        }

        /**
         * One case the library counts: the member it is made as, and how, of {@code value}. How is
         * kept and not written, since the union may turn out to have no way to a host after it was
         * asked: what reads the library is written where the union is.
         */
        record Arm(Member member, Supplier<String> made) {
        }

        public OneOf {
            members = List.copyOf(members);
        }

        @Override
        public Shape shape() {
            return new Shape.Leaf(Word.VALUE);
        }

        @Override
        public String owned(String run) {
            return borrows() ? path + "<" + run + ">" : path;
        }

        @Override
        public String view() {
            return "&" + owned();
        }

        @Override
        public List<String> given(String value) {
            StringBuilder arms = new StringBuilder("match " + value + " {");
            for (Member member : members) {
                String word = member.whole().given(member.whole().viewOf("held")).getFirst();
                arms.append(" ").append(path).append("::").append(member.variant())
                        .append("(held) => ").append(member.make() == null ? word
                                : "{ let word = " + word + "; unsafe { (" + reads.call(member.make())
                                + ")(word) } }").append(",");
            }
            return List.of(arms.append(" }").toString());
        }

        @Override
        public String of(List<String> words) {
            Objects.requireNonNull(told, "a union is handed to Rust only where it is told its case");
            StringBuilder arms = new StringBuilder("{ let value = " + words.getFirst() + "; match"
                    + " unsafe { (" + reads.call(told.which()) + ")(value) } {");
            for (int place = 0; place < told.arms().size(); place++) {
                Arm arm = told.arms().get(place);
                arms.append(" ").append(place).append(" => ").append(path).append("::")
                        .append(arm.member().variant()).append("(").append(arm.made().get())
                        .append("),");
            }
            return arms.append(" _ => unreachable!(\"the library answered a case the union does not"
                    + " have\"), } }").toString();
        }

        @Override
        public String viewOf(String owned) {
            return owned;
        }

    }

    /**
     * A function value, as the enum generated for its type: one the library made, which the enum
     * calls through the library, or a function of the host's own, which the library calls through
     * the run it is handed over in. Handed over as a reference to one, and handed to Rust as one
     * the library made.
     *
     * @param path    the enum, as {@code crate::m::Name}, which is good for a run
     * @param written the enum, written where something written holds a value of it
     */
    record Function(String path, Shape.FunctionOf shape, Written written) implements Crossing {

        @Override
        public void write() {
            written.now();
        }

        @Override
        public String owned(String run) {
            return path + "<" + run + ">";
        }

        @Override
        public String view() {
            return "&" + owned();
        }

        @Override
        public List<String> given(String value) {
            return List.of(path + "::__word(" + value + ", run)?");
        }

        @Override
        public String of(List<String> words) {
            return "unsafe { " + path + "::__held(library, " + words.getFirst() + ") }";
        }

        @Override
        public String viewOf(String owned) {
            return owned;
        }

    }

    /** What the view of each of {@code crossings} is, joined as the parameters of a signature say. */
    static String views(List<? extends Crossing> crossings) {
        return crossings.stream().map(Crossing::view).collect(Collectors.joining(", "));
    }
}
