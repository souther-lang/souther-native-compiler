package souther.nativecode;

import org.junit.jupiter.api.Test;
import souther.compiler.Compiler;
import souther.compiler.abort.AbortKind;
import souther.compiler.codegen.JvmAbortMapping;
import souther.compiler.generated.MemoryClassLoader;
import souther.compiler.jvm.BehaviorStandIns;
import souther.compiler.jvm.GeneratedClass;
import souther.compiler.jvm.GeneratedClasses;
import souther.compiler.observe.ObservedValue;
import souther.compiler.program.CheckedBehavior;
import souther.compiler.program.CheckedModule;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * {@code Some(e)} and {@code None} as expressions, a spread of any expression, and a function given
 * to a parameter by any expression, held to what the JVM answers for the same program.
 *
 * <p>The rows are the oracle where a run answers, as {@link ARowHoldsWhereverItIsRunTest} says. No
 * row states that a run ends, so a call that ends is made on both, and each is held to the reason
 * named beside it: here by the outcome, and on the JVM by the reason its runtime threw for.
 */
class AnOptionalASpreadAndAFunctionAreWrittenAsAnyExpressionTest {

    private static final String ANSWERING = """
            module forms

            data Pair = { a: Int, b: Int }
            data Rising = { a: Int, b: Int }
                invariant ordered = a < b
            data Held = { value: Int? }

            data Small = { n: Int }
            data Large = { n: Int }
            data Size = Small | Large
            data Sized = { size: Size? }

            let pair (n: Int): Pair = Pair { a = n, b = n + 1 }
            let coded (p: Pair): Int = p.a * 1000 + p.b
            let inc (n: Int): Int = n + 1
            let dec (n: Int): Int = n - 1
            let adder (k: Int): (Int) -> Int = x -> x + k
            let ap (f: (Int) -> Int, n: Int): Int = f(n)
            let apTwice (f: (Int) -> Int, n: Int): Int = f(f(n))
            let orElse (o: Option<Int>, d: Int): Int = match o with
                | Some v -> v
                | None -> d
            let small (n: Int): Option<Int> = if n < 10 then Some(n) else None
            let weigh (s: Size): Int = match s with
                | Small as x -> x.n
                | Large as x -> x.n * 100
            let ofSmall (f: (Small) -> Int, n: Int): Int = f(Small { n = n })
            let sizeOr (o: Option<Size>, d: Int): Int = match o with
                | Some s -> weigh(s)
                | None -> d
            partial let times (f: (Int) -> Int, k: Int, n: Int): Int =
                if k <= 0 then n else times(f, k - 1, f(n))

            behavior someHeld : (n: Int) -> Int
            let someHeld (n) = orElse(Some(n + 1), 0)

            behavior noneHeld : (n: Int) -> Int
            let noneHeld (n) = orElse(None, n)

            behavior chosen : (n: Int) -> Int
            let chosen (n) = orElse(if n > 0 then Some(n) else None, -1)

            behavior mapped : (n: Int) -> Int
            let mapped (n) = orElse(Option.map(inc, small(n)), -1)

            behavior mappedNone : (n: Int) -> Int
            let mappedNone (n) = {
                let nothing: Option<Int> = None
                orElse(Option.map(inc, nothing), n)
            }

            behavior nested : (n: Int) -> Int
            let nested (n) = {
                let o: Option<Option<Int>> = if n == 0 then None else if n < 0 then Some(None) else Some(Some(n))
                match o with
                    | None -> -1
                    | Some inner -> match inner with
                        | None -> -2
                        | Some v -> v
            }

            behavior kept : (n: Int) -> Int
            let kept (n) = List.sum(List.filterMap(x -> if x > n then Some(x * 2) else None, [ 1, 2, 3, 4 ]))

            behavior fieldSome : (n: Int) -> Int constructs Held
            let fieldSome (n) = orElse((Held { value = if n > 0 then Some(n) else None }).value, -1)

            behavior caseHeld : (n: Int) -> Int
            let caseHeld (n) = sizeOr(Some(Large { n = n }), 0) + sizeOr(None, 5)

            behavior sized : (n: Int) -> Int constructs Sized, Small
            let sized (n) = sizeOr((Sized { size = Some(Small { n = n }) }).size, -1)

            behavior equalNone : (n: Int) -> Int
            let equalNone (n) = (if small(n) == None then 1 else 0) + (if None /= small(n) then 10 else 0)
                + (if Some(3) == small(n) then 100 else 0)

            behavior equalDeep : (n: Int, over: Int) -> Int
            let equalDeep (n, over) = {
                let xs = List.filter(x -> x > over, [ 1, 2 ])
                let one = if (None, xs) == (small(n), []) then 1 else 0
                let two = if [] == xs then 10 else 0
                let three = if Some([]) == Some(xs) then 100 else 0
                one + two + three
            }

            behavior spreadCall : (n: Int) -> Int constructs Pair
            let spreadCall (n) = coded(Pair { ...pair(n), b = 9 })

            behavior spreadIf : (n: Int) -> Int constructs Pair
            let spreadIf (n) = coded(Pair { ...if n > 0 then pair(n) else pair(0), a = 7 })

            behavior spreadMatch : (n: Int) -> Int constructs Pair
            let spreadMatch (n) = coded(Pair { ...match small(n) with
                | Some v -> pair(v)
                | None -> pair(0), a = 7 })

            behavior spreadBlock : (n: Int) -> Int constructs Pair
            let spreadBlock (n) = coded(Pair { ...{ let m = n * 2 pair(m) }, a = 1 })

            behavior spreadTwo : (n: Int) -> Int constructs Pair
            let spreadTwo (n) = coded(Pair { ...pair(n), ...pair(100) })

            behavior spreadOver : (n: Int) -> Int constructs Pair
            let spreadOver (n) = coded(Pair { ...pair(n), a = 1, b = 2 })

            behavior spreadTry : (n: Int) -> Int constructs Pair, Rising
            let spreadTry (n) = if (Rising { ...pair(n), b = 9 }) as r then r.a else -1

            behavior spreadGuard : (n: Int) -> Int constructs Pair, Rising
            let spreadGuard (n) = {
                guard Rising { ...pair(n), b = 9 } as r else
                    | ordered -> -1
                r.a
            }

            behavior fnIf : (n: Int) -> Int
            let fnIf (n) = ap(if n > 0 then inc else dec, n)

            behavior fnIfTwice : (n: Int) -> Int
            let fnIfTwice (n) = apTwice(if n > 0 then x -> x * 3 else dec, n)

            behavior fnCall : (n: Int) -> Int
            let fnCall (n) = ap(adder(n), n)

            behavior fnBlock : (n: Int) -> Int
            let fnBlock (n) = ap({ let k = n * 2 x -> x + k }, n)

            behavior fnMatch : (n: Int) -> Int
            let fnMatch (n) = ap(match small(n) with
                | Some v -> adder(v)
                | None -> dec, n)

            behavior fnNamed : (n: Int) -> Int
            let fnNamed (n) = {
                let f = if n > 0 then inc else adder(10)
                let g = f
                g(n) + ap(f, n)
            }

            behavior fnRecursive : (n: Int) -> Int
            let fnRecursive (n) = times(if n > 0 then inc else adder(5), 3, n)

            behavior fnLibrary : (n: Int) -> Int
            let fnLibrary (n) = List.sum(List.map(if n > 0 then inc else adder(n), [ 1, 2, 3 ]))

            behavior fnOfSum : (n: Int) -> Int
            let fnOfSum (n) = {
                let g: (Size) -> Int = weigh
                ofSmall(g, n) + ofSmall(if n > 0 then g else s -> s.n - 1, n)
            }

            behavior fnAnswersCase : (n: Int) -> Int
            let fnAnswersCase (n) = {
                let f: (Int) -> Size = if n > 0 then x -> Small { n = x } else x -> Large { n = x }
                weigh(f(n))
            }

            behavior fnInOption : (n: Int) -> Int
            let fnInOption (n) = {
                let o: Option<(Int) -> Int> = if n > 0 then Some(adder(n)) else None
                match o with
                    | Some f -> f(1)
                    | None -> 0
            }

            behavior fnInTuple : (n: Int) -> Int
            let fnInTuple (n) = {
                let (f, k) = if n > 0 then (adder(n), 1) else (dec, 2)
                f(k)
            }

            data Present = { value: Int? }
                invariant present = value /= None
            data Filled = { value: Int? }
                invariant some = value == Some(3) || value == None

            let stopped (n: Int): Pair = if n < 0 then unreachable "below nought" else pair(n)
            let ignoring (f: (Int) -> Int, n: Int): Int = n

            behavior chosenBare : (n: Int) -> Int
            let chosenBare (n) = orElse(if n > 0 then n else None, -1)

            behavior someWorkedOut : (n: Int) -> Int
            let someWorkedOut (n) = match Some(n + 1) with
                | Some v -> 1
                | None -> 0

            behavior clauseNone : (n: Int) -> Int constructs Present
            let clauseNone (n) = if (Present { value = small(n) }) as p then 1 else 0

            behavior clauseSome : (n: Int) -> Int constructs Filled
            let clauseSome (n) = if (Filled { value = small(n) }) as p then 1 else 0

            behavior present : (p: Present) -> Int
            let present (p) = orElse(p.value, -1)

            behavior ensured : (n: Int) -> Held constructs Held
                ensures n < 10 || value.value == None
            let ensured (n) = Held { value = small(n) }

            behavior spreadOrder : (m: Int, n: Int) -> Int constructs Pair
            let spreadOrder (m, n) = coded(Pair { ...pair(m), ...stopped(n), a = 1, b = 2 })

            behavior spreadOrderBack : (m: Int, n: Int) -> Int constructs Pair
            let spreadOrderBack (m, n) = coded(Pair { ...stopped(n), ...pair(m), a = 1, b = 2 })

            behavior fnIgnored : (n: Int) -> Int
            let fnIgnored (n) = ignoring(adder(n + 1), n)

            behavior asked : (n: Int) -> Int

            behavior fnInjected : (n: Int) -> Int depends on asked
            let fnInjected (n, asked) = List.sum(List.map(asked, [ n, n + 1 ])) + ap(asked, n)

            behavior fnBehavior : (n: Int) -> Int
            let fnBehavior (n) = ap(someHeld, n) + ap(if n > 0 then someHeld else dec, n)

            behavior heldOr : (h: Held) -> Int
            let heldOr (h) = orElse(if h.value /= None then h.value else None, -1)

            data One = { ...Pair, one: Int }
            data Two = { ...Pair, two: Int }
            data Either = One | Two
            let either (n: Int): Either =
                if n > 0 then One { a = n, b = 0, one = 1 } else Two { a = 5, b = 0, two = 2 }

            behavior spreadSum : (n: Int) -> Int constructs One, Two, Pair
            let spreadSum (n) = coded(Pair { ...either(n), b = 9 })

            behavior ensuredRead : (n: Int) -> Int
            let ensuredRead (n) = orElse(ensured(n).value, -1)

            // What the wasm backend refuses by name, and this one writes.
            behavior fnInList : (n: Int) -> Int
            let fnInList (n) = {
                let hs: List<(Int) -> Int> = [ x -> x + 1, x -> x * 2 ]
                List.fold((acc, h) -> acc * 100 + h(n), 0, hs)
            }

            behavior fnInListOfOptional : (n: Int) -> Int
            let fnInListOfOptional (n) =
                List.sum(List.filterMap(o -> Option.map(h -> h(n), o), [ Some(inc), None, Some(adder(n)) ]))

            behavior fnInMap : (n: Int) -> Int
            let fnInMap (n) = match Map.get(n, Map.insert(1, inc, Map.insert(2, adder(40), Map.empty))) with
                | Some h -> h(n)
                | None -> -1

            fake asked
                | _ -> 4

            example someHeld
                | "a value written in Some" : (1) -> 2

            example noneHeld
                | "None written where the parameter says of what" : (7) -> 7

            example chosen
                | "a choice that comes to Some" : (3) -> 3
                | "a choice that comes to None" : (0) -> -1

            example chosenBare
                | "a choice whose value is wrapped by the position" : (3) -> 3
                | "a choice of a value or None that comes to None" : (0) -> -1

            example mapped
                | "Option.map over a value held" : (4) -> 5
                | "Option.map over no value" : (10) -> -1

            example mappedNone
                | "Option.map over a None bound to a name" : (6) -> 6

            example nested
                | "an optional in an optional, neither held" : (0) -> -1
                | "an optional in an optional, the outer one held" : (-3) -> -2
                | "an optional in an optional, both held" : (5) -> 5

            example kept
                | "a step that answers Some and None to List.filterMap" : (2) -> 14
                | "a step that answers None to every element" : (9) -> 0

            example fieldSome
                | "Some given to an optional field" : (3) -> 3
                | "None given to an optional field" : (0) -> -1

            example caseHeld
                | "Some of a case where an optional of its sum is taken" : (2) -> 205

            example sized
                | "Some of a case in an optional field of its sum" : (3) -> 3

            example someWorkedOut
                | "what Some holds is worked out though no arm reads it" : (1) -> 1

            example equalNone
                | "a value held, compared with None and with Some" : (3) -> 110
                | "another value held, compared with None and with Some" : (4) -> 10
                | "no value held, compared with None and with Some" : (10) -> 1

            example equalDeep
                | "None and [] each beside what says of what" : (10, 2) -> 111
                | "a filled list beside [], and no value beside None" : (10, 1) -> 0
                | "an empty list beside [], and a value held beside None" : (2, 2) -> 110

            example clauseNone
                | "a clause that asks for no None, kept" : (3) -> 1
                | "a clause that asks for no None, not kept" : (10) -> 0

            example clauseSome
                | "a clause that names Some and None, kept by Some" : (3) -> 1
                | "a clause that names Some and None, kept by None" : (10) -> 1
                | "a clause that names Some and None, not kept" : (4) -> 0

            example present
                | "an argument held to a clause that names None" : (Present { value = 3 }) -> 3

            example heldOr
                | "an argument that holds nothing, given where a value may be absent" : (Held { value = None }) -> -1
                | "an argument that holds a value, given where one may be absent" : (Held { value = 3 }) -> 3

            example ensuredRead
                | "an answer that keeps a rule naming None by holding none" : (10) -> -1
                | "an answer that keeps a rule naming None by what it was given" : (3) -> 3

            example spreadCall
                | "a spread of a call" : (1) -> 1009

            example spreadIf
                | "a spread of a choice, the one way" : (3) -> 7004
                | "a spread of a choice, the other way" : (-3) -> 7001

            example spreadMatch
                | "a spread of a match on a value held" : (4) -> 7005
                | "a spread of a match on no value" : (12) -> 7001

            example spreadBlock
                | "a spread of a block" : (3) -> 1007

            example spreadTwo
                | "two spreads that supply the same fields, the first written supplying them" : (1) -> 1002

            example spreadSum
                | "a spread of a sum whose cases share the fields" : (3) -> 3009
                | "a spread of a sum whose cases share the fields, by its other case" : (-3) -> 5009

            example spreadOver
                | "a spread whose every field is written over" : (7) -> 1002

            example spreadTry
                | "a spread in an attempt that holds" : (1) -> 1
                | "a spread in an attempt that does not hold" : (9) -> -1

            example spreadGuard
                | "a spread in a guard that holds" : (1) -> 1
                | "a spread in a guard that does not hold" : (9) -> -1

            example spreadOrder
                | "two spreads written over, both worked out" : (7, 10) -> 1002

            example spreadOrderBack
                | "two spreads written over in the other order, both worked out" : (7, 10) -> 1002

            example fnIf
                | "a function chosen by an if, the one way" : (3) -> 4
                | "a function chosen by an if, the other way" : (-3) -> -4

            example fnIfTwice
                | "a chosen function applied twice, the one way" : (2) -> 18
                | "a chosen function applied twice, the other way" : (-2) -> -4

            example fnCall
                | "a function a call answers" : (4) -> 8

            example fnBlock
                | "a function a block answers" : (3) -> 9

            example fnMatch
                | "a function a match answers, from a value held" : (4) -> 8
                | "a function a match answers, from no value" : (20) -> 19

            example fnNamed
                | "a chosen function under two names, the one way" : (2) -> 6
                | "a chosen function under two names, the other way" : (-2) -> 16

            example fnRecursive
                | "a chosen function handed to a definition that calls itself, the one way" : (2) -> 5
                | "a chosen function handed to a definition that calls itself, the other way" : (-2) -> 13

            example fnLibrary
                | "a chosen function handed to the library, the one way" : (2) -> 9
                | "a chosen function handed to the library, the other way" : (-1) -> 3

            example fnOfSum
                | "a function of a sum given where one of a case is taken, the one way" : (4) -> 8
                | "a function of a sum given where one of a case is taken, the other way" : (-4) -> -9

            example fnAnswersCase
                | "a function that answers a case where one of the sum is, the one way" : (3) -> 3
                | "a function that answers a case where one of the sum is, the other way" : (-3) -> -300

            example fnInOption
                | "a function held in Some" : (4) -> 5
                | "no function held" : (-4) -> 0

            example fnInTuple
                | "a function in a tuple, the one way" : (4) -> 5
                | "a function in a tuple, the other way" : (-4) -> 1

            example fnIgnored
                | "a function given to a parameter nothing applies" : (3) -> 3

            example fnBehavior
                | "a behavior given where a function is, and one chosen, the one way" : (3) -> 8
                | "a behavior given where a function is, and one chosen, the other way" : (-3) -> -6

            example fnInjected
                | "a behavior a host implements, given to the library and to a helper" : (3) -> 12

            example fnInList
                | "functions in a list, each applied in turn" : (5) -> 610

            example fnInListOfOptional
                | "functions and no function in a list" : (5) -> 16

            example fnInMap
                | "a function in a map" : (1) -> 2
                | "another function in the map" : (2) -> 42
                | "no function under the key" : (3) -> -1
            """;

    private static final Fixture<Running> ANSWERING_BUILT = Running.fixture(ANSWERING);

    @Test
    void everyRowHoldsWhenTheNativeObjectAnswersIt() throws Exception {
        ARowHoldsWhereverItIsRunTest.assertEveryRowHolds(ANSWERING_BUILT);
    }

    /**
     * What is worked out though nothing reads what it comes to: what {@code Some} holds, a spread
     * whose fields are written over, ahead of an attempt or not, and a function nothing applies. Two
     * spreads that end the run for different reasons say which is worked out first. A rule of an
     * answer that overflows ends the run for that and not for the rule, and one operation that may
     * end it for two reasons ends it for the one it met.
     */
    private static final String ENDING = """
            module ending exposing ( Pair, held, spreadOver, spreadCall, spreadTry, spreadOrder, spreadOrderBack, ignored, ruled, remainder )

            data Pair = { a: Int, b: Int }
            data Rising = { a: Int, b: Int }
                invariant ordered = a < b

            let pair (n: Int): Pair = Pair { a = n, b = n + 1 }
            let stopped (n: Int): Pair = if n < 0 then unreachable "below nought" else pair(n)
            let adder (k: Int): (Int) -> Int = x -> x + k
            let ignoring (f: (Int) -> Int, n: Int): Int = n

            behavior held : (n: Int) -> Int
            let held (n) = match Some(n + 1) with
                | Some v -> 1
                | None -> 0

            behavior spreadOver : (n: Int) -> Pair constructs Pair
            let spreadOver (n) = Pair { ...pair(n), a = 1, b = 2 }

            behavior spreadCall : (n: Int) -> Pair constructs Pair
            let spreadCall (n) = Pair { ...pair(n), b = 9 }

            behavior spreadTry : (n: Int) -> Int constructs Pair, Rising
            let spreadTry (n) = if (Rising { ...pair(n), b = 9 }) as r then r.a else -1

            behavior spreadOrder : (m: Int, n: Int) -> Pair constructs Pair
            let spreadOrder (m, n) = Pair { ...pair(m), ...stopped(n), a = 1, b = 2 }

            behavior spreadOrderBack : (m: Int, n: Int) -> Pair constructs Pair
            let spreadOrderBack (m, n) = Pair { ...stopped(n), ...pair(m), a = 1, b = 2 }

            behavior ignored : (n: Int) -> Int
            let ignored (n) = ignoring(adder(n + 1), n)

            behavior ruled : (n: Int) -> Int
                ensures value < n + 10
            let ruled (n) = n

            behavior remainder : (n: Int, by: Int) -> Int
            let remainder (n, by) = Int.floorMod(n + 1, by)
            """;

    private static final Fixture<Running> ENDING_BUILT = Running.fixture(ENDING);

    /** The same module as the classes the JVM backend writes for it. */
    private static final Fixture<ClassLoader> ENDING_ON_THE_JVM = Fixture.of(
            () -> new MemoryClassLoader(Compiler.compile(ENDING),
                    AnOptionalASpreadAndAFunctionAreWrittenAsAnyExpressionTest.class.getClassLoader()));

    /** A call that ends, and what it ends for. */
    private record Ends(String behavior, List<Long> handed, AbortKind with) {
    }

    private static final List<Ends> ENDS = List.of(
            new Ends("held", List.of(Long.MAX_VALUE), AbortKind.REQUIRED_FORM_HAS_NO_PLACE),
            new Ends("spreadOver", List.of(Long.MAX_VALUE), AbortKind.REQUIRED_FORM_HAS_NO_PLACE),
            new Ends("spreadCall", List.of(Long.MAX_VALUE), AbortKind.REQUIRED_FORM_HAS_NO_PLACE),
            new Ends("spreadTry", List.of(Long.MAX_VALUE), AbortKind.REQUIRED_FORM_HAS_NO_PLACE),
            new Ends("spreadOrder", List.of(Long.MAX_VALUE, -1L),
                    AbortKind.REQUIRED_FORM_HAS_NO_PLACE),
            new Ends("spreadOrder", List.of(1L, -1L), AbortKind.UNREACHABLE_REACHED),
            new Ends("spreadOrderBack", List.of(Long.MAX_VALUE, -1L),
                    AbortKind.UNREACHABLE_REACHED),
            new Ends("spreadOrderBack", List.of(Long.MAX_VALUE, 10L),
                    AbortKind.REQUIRED_FORM_HAS_NO_PLACE),
            new Ends("ignored", List.of(Long.MAX_VALUE), AbortKind.REQUIRED_FORM_HAS_NO_PLACE),
            new Ends("ruled", List.of(Long.MAX_VALUE), AbortKind.REQUIRED_FORM_HAS_NO_PLACE),
            new Ends("remainder", List.of(Long.MAX_VALUE, 0L),
                    AbortKind.REQUIRED_FORM_HAS_NO_PLACE),
            new Ends("remainder", List.of(1L, 0L), AbortKind.DIVISION_BY_ZERO));

    @Test
    void aCallThatEndsHereEndsForTheReasonNamed() throws Exception {
        Running running = ENDING_BUILT.get();
        CheckedModule module = running.program().modules().getFirst();
        List<RunOutcome> ended = new ArrayList<>();
        for (Ends each : ENDS) {
            CheckedBehavior behavior = module.behaviors().stream()
                    .filter(it -> it.name().name().equals(each.behavior()))
                    .findFirst().orElseThrow();
            ended.add(running.answeredOrEnded(module, behavior, each.handed().stream()
                    .map(it -> (ObservedValue) new ObservedValue.Integer(it)).toList()));
        }

        assertThat(ended).containsExactlyElementsOf(ENDS.stream()
                .map(it -> (RunOutcome) new RunOutcome.Aborted(it.with())).toList());
    }

    @Test
    void theSameCallEndsForItOnTheJvm() throws Exception {
        List<Optional<AbortKind>> ended = new ArrayList<>();
        for (Ends each : ENDS) {
            Class<?> behavior = GeneratedClasses.load(ENDING_ON_THE_JVM.get(),
                    new GeneratedClass.BehaviorInterface("ending", each.behavior()));
            Object made = behavior.getMethod("of").invoke(null);
            InvocationTargetException thrown = catchThrowableOfType(InvocationTargetException.class,
                    () -> BehaviorStandIns.appliedBy(behavior).invoke(made, each.handed().toArray()));
            assertThat(thrown).describedAs("%s ends", each).isNotNull();
            ended.add(JvmAbortMapping.kindOf(thrown.getCause()));
        }

        assertThat(ended).containsExactlyElementsOf(ENDS.stream()
                .map(it -> Optional.of(it.with())).toList());
    }
}
