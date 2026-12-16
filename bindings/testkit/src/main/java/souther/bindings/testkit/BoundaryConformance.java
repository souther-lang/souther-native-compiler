package souther.bindings.testkit;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What every binding answers alike at the boundary: one model, the values a host hands it, and
 * the one transcript each binding's host prints for them. A binding renders each value into its
 * own language's literal and each outcome as this says, and is held to {@link #ANSWERED} as it
 * stands, so where two bindings answer differently one of them is wrong.
 *
 * <p>A value a host hands a type's decoder is what its Raoh observes, and the issues are the
 * model's judgment of it, at the place it was found: a missing member, a null, which a decoder
 * that requires its input reads as one, a value of another kind, a container of the other kind,
 * keys a JSON Pointer has to escape or that are digits, and containers nested to the deepest the
 * form carries, one short of it and one past it, the innermost an array, an object or a value that
 * is no container. A value read is printed as what its type's encoder writes of it and as what a
 * behavior reading inside it answers, so that a value read wrong is seen even where the encoder
 * would write it right.
 *
 * <p>A map a host hands over is refused where two of its keys are one by the model's equality,
 * which only the library can say: the same key twice, with one value or two, two texts that are
 * one once the library puts them in NFC, a map inside a list and inside an option, and a map an
 * implementation answers. Who refused is printed too: an implementation that fails, whether with
 * an error of its own or with the refusal of a call it made itself and passes on, is the host's
 * own failure and not a refusal of the call that reached it. Two keys a host's own map had already
 * made one are not here: no host can hand them over. Two keys that differ and hash alike are the
 * runtime's own test, where the hash can be chosen.
 *
 * <p>Only values every host writes as the same value of Raoh's input model are here: a number is
 * a host's integer, which every adapter reads as the integer it is. A host's floating point
 * number is not, since how an adapter maps a host's value onto the input model is outside Raoh's
 * specification, and raoh-go reads a {@code float64} 2.0 as an integer where the others need not.
 * That, PHP's {@code []}, which its Raoh reads as an array and as an object, and a value no Raoh
 * reads, which only some hosts can write, are each binding's own; so is a place an issue names
 * held as a key or an index, where only Go's Raoh holds the difference.
 */
public final class BoundaryConformance {

    private BoundaryConformance() {
    }

    /** The model, as module {@value #MODULE}. */
    public static final String MODULE = "conform";

    public static final String MODEL = """
            module conform exposing ( Quantity, Line, Basket, Scores, Kept,
                                      measured, scored, total, totals, held, heavy )

            data Quantity = Int
                invariant value > 0
            data Line = { sku: String, quantity: Quantity }
            data Basket = { lines: List<Line>, note: Option<String> }
            data Scores = { byName: Map<String, Quantity> }

            behavior measured : (b: Basket) -> Int
            let measured (b) = List.length(b.lines) * 10 + (match b.note with
                | Some n -> String.length(n)
                | None -> 0)

            behavior scored : (s: Scores) -> Int
            let scored (s) = Map.size(s.byName)

            behavior total : (m: Map<String, Int>) -> Int
            let total (m) = Map.fold((acc, k, v) -> acc + v, 0, m)

            behavior totals : (ms: List<Map<String, Int>>) -> Int
            let totals (ms) = List.length(ms)

            data Kept = { counts: Map<String, Int>? }

            behavior held : (k: Kept) -> Int
            let held (k) = match k.counts with
                | Some x -> Map.size(x)
                | None -> -1

            behavior weighed : (n: Int) -> Map<String, Int>

            behavior heavy : (n: Int) -> Int
                depends on weighed
            let heavy (n, weighed) = Map.size(weighed(n))
            """;

    /** A value as every host's Raoh observes one, which a binding writes as its own literal. */
    public sealed interface Value {

        /** An object, its members in order. */
        record Obj(List<Member> members) implements Value {

            public Obj {
                members = List.copyOf(members);
            }
        }

        /** One member of an object. */
        record Member(String key, Value value) {
        }

        /** An array. */
        record Arr(List<Value> elements) implements Value {

            public Arr {
                elements = List.copyOf(elements);
            }
        }

        /** Text. */
        record Text(String text) implements Value {
        }

        /** A whole number, as a host's integer. */
        record Whole(long number) implements Value {
        }

        /** A truth. */
        record Truth(boolean truth) implements Value {
        }

        /** Null. */
        record Null() implements Value {
        }

        /**
         * {@code inner} inside {@code levels} arrays, each holding the next alone: a host builds
         * it with a loop of its own, since its literal would be as deep.
         */
        record Nested(int levels, Value inner) implements Value {
        }
    }

    /**
     * A value handed to the decoder of {@code type}, printed as {@code name: } and the outcome; and
     * where {@code asked} names a behavior taking the type, what it answers of the value read.
     */
    public record Reading(String name, String type, Value value, Optional<String> asked) {

        Reading(String name, String type, Value value) {
            this(name, type, value, Optional.empty());
        }
    }

    /** A key and its value, a pair of a map handed over as the list of its pairs. */
    public record Pair(String key, long value) {
    }

    /** The behavior a handing calls. */
    public enum Into {
        /** {@code total}, handed the one map. */
        TOTAL,
        /** {@code totals}, handed the maps as a list. */
        TOTALS,
        /**
         * {@code held}, handed a {@code Kept} built with the one map as some of its optional
         * field, or none where there is none. A parameter holds no optional of its own, so an
         * optional map crosses as a field.
         */
        HELD
    }

    /** Maps handed to a behavior, printed as {@code name: } and the outcome. */
    public record Handing(String name, Into into, List<List<Pair>> maps) {

        public Handing {
            maps = maps.stream().map(List::copyOf).toList();
            if (into != Into.TOTALS && maps.size() > 1) {
                throw new IllegalArgumentException(into + " is handed one map at most");
            }
        }
    }

    /** What an implementation of {@code weighed} does when {@code heavy} reaches it. */
    public enum Does {
        /** Answers {@link Answering#pairs()}. */
        ANSWERS,
        /** Fails with an error of its own. */
        FAILS,
        /**
         * Calls {@code total} with {@link Answering#pairs()} itself and, refused, fails with the
         * refusal it was answered, as its own failure.
         */
        PASSES_ON
    }

    /** What an implementation of {@code weighed} does for {@code heavy}, with the pairs it uses. */
    public record Answering(String name, Does does, List<Pair> pairs) {

        public Answering {
            pairs = List.copyOf(pairs);
        }
    }

    private static Value.Obj obj(Object... keysAndValues) {
        List<Value.Member> members = new ArrayList<>();
        for (int at = 0; at < keysAndValues.length; at += 2) {
            members.add(new Value.Member((String) keysAndValues[at], (Value) keysAndValues[at + 1]));
        }
        return new Value.Obj(members);
    }

    private static Value.Arr arr(Value... elements) {
        return new Value.Arr(List.of(elements));
    }

    private static Value text(String text) {
        return new Value.Text(text);
    }

    private static Value whole(long number) {
        return new Value.Whole(number);
    }

    private static final Value NULL = new Value.Null();

    /** How many containers the host value form, and text, nest at most. */
    public static final int DEEPEST = 200;

    private static Value line(String sku, long quantity) {
        return obj("sku", text(sku), "quantity", whole(quantity));
    }

    private static Reading scored(String name, String key) {
        return new Reading(name, "Scores", obj("byName", obj(key, whole(0))));
    }

    /** {@code inner} as the innermost of {@code containers} containers, itself one of them. */
    private static Reading nested(String name, int containers, Value inner) {
        return new Reading(name, "Quantity", new Value.Nested(containers - 1, inner));
    }

    /** What is handed to a type's decoder. */
    public static final List<Reading> READINGS = List.of(
            new Reading("a line", "Line", line("a", 2)),
            new Reading("a line without its quantity", "Line", obj("sku", text("a"))),
            new Reading("a line of a null quantity", "Line", obj("sku", text("a"), "quantity", NULL)),
            new Reading("a quantity of 0", "Quantity", whole(0)),
            new Reading("a quantity of true", "Quantity", new Value.Truth(true)),
            new Reading("a quantity of text", "Quantity", text("2")),
            new Reading("a line of an array", "Line", arr(text("a"), whole(2))),
            new Reading("a basket", "Basket",
                    obj("lines", arr(line("a", 1), line("b", 3)), "note", text("gift")),
                    Optional.of("measured")),
            new Reading("a basket of a null note", "Basket", obj("lines", arr(line("a", 1)), "note", NULL),
                    Optional.of("measured")),
            new Reading("a basket without its note", "Basket", obj("lines", arr()), Optional.of("measured")),
            new Reading("a basket, its second line of 0", "Basket",
                    obj("lines", arr(line("a", 1), line("b", 0)))),
            new Reading("a basket of an object of lines", "Basket", obj("lines", obj("0", line("a", 1)))),
            new Reading("scores", "Scores", obj("byName", obj("x", whole(1), "y", whole(2))),
                    Optional.of("scored")),
            new Reading("scores of none", "Scores", obj("byName", obj()), Optional.of("scored")),
            new Reading("scores of an array", "Scores", obj("byName", arr(whole(1)))),
            scored("scores keyed 0", "0"),
            scored("scores keyed by nothing", ""),
            scored("scores keyed a/b", "a/b"),
            scored("scores keyed m~n", "m~n"),
            nested("199 containers, the innermost an empty array", DEEPEST - 1, arr()),
            nested("200 containers, the innermost an empty array", DEEPEST, arr()),
            nested("200 containers, the innermost an empty object", DEEPEST, obj()),
            nested("201 containers, the innermost an empty array", DEEPEST + 1, arr()),
            nested("201 containers, the innermost an empty object", DEEPEST + 1, obj()),
            new Reading("200 containers around a null", "Quantity", new Value.Nested(DEEPEST, NULL)));

    private static Pair pair(String key, long value) {
        return new Pair(key, value);
    }

    /** Maps handed over. */
    public static final List<Handing> HANDINGS = List.of(
            new Handing("total of a and b", Into.TOTAL, List.of(List.of(pair("a", 1), pair("b", 2)))),
            new Handing("total of a twice, one value", Into.TOTAL,
                    List.of(List.of(pair("a", 1), pair("a", 1)))),
            new Handing("total of a twice, two values", Into.TOTAL,
                    List.of(List.of(pair("a", 1), pair("a", 2)))),
            new Handing("total of é composed and not", Into.TOTAL, List.of(
                    List.of(pair("é", 1), pair("é", 2)))),
            new Handing("totals, the second keyed b twice", Into.TOTALS, List.of(
                    List.of(pair("a", 1)), List.of(pair("b", 1), pair("b", 2)))),
            new Handing("totals, each keyed once", Into.TOTALS, List.of(
                    List.of(pair("a", 1)), List.of(pair("b", 1), pair("c", 2)))),
            new Handing("held, some keyed a twice", Into.HELD, List.of(List.of(pair("a", 1), pair("a", 2)))),
            new Handing("held, some keyed a and b", Into.HELD, List.of(List.of(pair("a", 1), pair("b", 2)))),
            new Handing("held, none", Into.HELD, List.of()));

    /** Maps an implementation answers, and the failures it comes to instead. */
    public static final List<Answering> ANSWERINGS = List.of(
            new Answering("heavy, answered a and b", Does.ANSWERS, List.of(pair("a", 5), pair("b", 1))),
            new Answering("heavy, answered a twice", Does.ANSWERS, List.of(pair("a", 5), pair("a", 1))),
            new Answering("heavy, failing on its own", Does.FAILS, List.of()),
            new Answering("heavy, passing on a refusal of its own call", Does.PASSES_ON,
                    List.of(pair("a", 5), pair("a", 1))));

    /**
     * What a host prints: each reading as {@code ok}, what the type's encoder writes of the value
     * and, where a behavior is asked of it, {@code asked} and what it answers; or its issues, each
     * {@code [path code]} with {@code key=} and the message key where it is not the code, the path
     * a JSON Pointer and {@code /} for the root. Each handing and answering as {@code answered} and
     * the number, {@code refused} where the call was refused for a duplicate key, the call's own
     * and nobody else's, or {@code host's own} where the implementation's own failure came back;
     * and {@code then} and what {@code total} of {@code a} answers after all of them.
     */
    public static final String ANSWERED = """
            a line: ok {"sku":"a","quantity":2}
            a line without its quantity: [/quantity required]
            a line of a null quantity: [/quantity required]
            a quantity of 0: [/ out_of_range key=out_of_range.positive]
            a quantity of true: [/ type_mismatch]
            a quantity of text: [/ type_mismatch]
            a line of an array: [/ type_mismatch]
            a basket: ok {"lines":[{"sku":"a","quantity":1},{"sku":"b","quantity":3}],"note":"gift"} asked 24
            a basket of a null note: ok {"lines":[{"sku":"a","quantity":1}]} asked 10
            a basket without its note: ok {"lines":[]} asked 0
            a basket, its second line of 0: [/lines/1/quantity out_of_range key=out_of_range.positive]
            a basket of an object of lines: [/lines type_mismatch]
            scores: ok {"byName":{"x":1,"y":2}} asked 2
            scores of none: ok {"byName":{}} asked 0
            scores of an array: [/byName type_mismatch]
            scores keyed 0: [/byName/0 out_of_range key=out_of_range.positive]
            scores keyed by nothing: [/byName/ out_of_range key=out_of_range.positive]
            scores keyed a/b: [/byName/a~1b out_of_range key=out_of_range.positive]
            scores keyed m~n: [/byName/m~0n out_of_range key=out_of_range.positive]
            199 containers, the innermost an empty array: [/ type_mismatch]
            200 containers, the innermost an empty array: [/ type_mismatch]
            200 containers, the innermost an empty object: [/ type_mismatch]
            201 containers, the innermost an empty array: [/ invalid_format]
            201 containers, the innermost an empty object: [/ invalid_format]
            200 containers around a null: [/ type_mismatch]
            total of a and b: answered 3
            total of a twice, one value: refused
            total of a twice, two values: refused
            total of é composed and not: refused
            totals, the second keyed b twice: refused
            totals, each keyed once: answered 2
            held, some keyed a twice: refused
            held, some keyed a and b: answered 2
            held, none: answered -1
            heavy, answered a and b: answered 2
            heavy, answered a twice: refused
            heavy, failing on its own: host's own
            heavy, passing on a refusal of its own call: host's own
            then: answered 1
            """;
}
