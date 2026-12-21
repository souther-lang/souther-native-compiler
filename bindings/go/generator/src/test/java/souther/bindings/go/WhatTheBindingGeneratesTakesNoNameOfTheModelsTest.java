package souther.bindings.go;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.BindingInput;
import souther.bindings.Manifest;
import souther.bindings.NotBindable;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A model calls its own things what it likes. What the binding generates is in packages no name
 * of a model reaches, so a type, a behavior or a field called what the binding calls something is
 * written as the model says, with everything the binding generates for it, and what a host is
 * offered for one declaration does not change with what else is declared.
 */
class WhatTheBindingGeneratesTakesNoNameOfTheModelsTest {

    /**
     * Fields called what a value is held by and what the binding does with one, types called what
     * the binding writes for a type and for a behavior, behaviors called a word of Go's and a
     * word of the binding's, and a type and a behavior called what no import path has a part
     * called.
     */
    private static final String NAMES = """
            module m exposing ( Order, Paid, Unpaid, State, NewOrder, OrderCase, OrderDecoder,
                                DecodeOrder, StateCase, StateFromPaid, StateKept, CaseKept, PickImplementation,
                                ImplementPick, PickExamples, BindUseIt, UseItBound, Result, Bound,
                                Call, Case, New, Which, Behavior, Tri, Kept, orderOf, stateOf, useIt,
                                pickBound, select, main, calling, bind, triOf, CON, nul,
                                Counted, Twice, countedOf, twiceOf )

            data Order = { ref__: Int, cap__: Int, host__: Int, encode: Int, decode: Int,
                           which: Int, call: Int, ref: Int, string: String, error: String,
                           goString: String }
            data Counted = { string: Int, error: Bool, goString: Int }
            data Twice = { string: String, string_: Int }

            behavior countedOf : (n: Int) -> Counted
            let countedOf (n) = Counted { string = n, error = true, goString = n + 1 }

            behavior twiceOf : (n: Int) -> Twice
            let twiceOf (n) = Twice { string = "t", string_ = n }
            data Paid
            data Unpaid = Int
            data State = Paid | Unpaid

            data Kept = Int
            data Hidden = Int
            data Tri = Kept | Hidden | Paid

            data NewOrder = Int
            data OrderCase = Int
            data OrderDecoder = Int
            data DecodeOrder = Int
            data StateCase = Int
            data StateFromPaid = Int
            data StateKept = Int
            data CaseKept = Int
            data PickImplementation = Int
            data ImplementPick = Int
            data PickExamples = Int
            data BindUseIt = Int
            data UseItBound = Int
            data Result = Int
            data Bound = Int
            data Call = Int
            data Case = Int
            data New = Int
            data Which = Int
            data Behavior = Int

            behavior orderOf : (n: Int) -> Order
            let orderOf (n) = Order { ref__ = n, cap__ = n + 1, host__ = n + 2, encode = n + 3,
                                      decode = n + 4, which = n + 5, call = n + 6, ref = n + 7,
                                      string = "s", error = "e", goString = "g" }

            behavior stateOf : (n: Int) -> State
            let stateOf (n) = if n > 0 then Paid else Unpaid(n)

            behavior pick : (n: Int) -> Int

            behavior useIt : (n: Int) -> Int
                depends on pick
            let useIt (n, pick) = pick(n)

            behavior pickBound : (n: Int) -> Int
            let pickBound (n) = n + 10

            behavior select : (n: Int) -> Int
            let select (n) = n + 20

            behavior main : (n: Int) -> Int
            let main (n) = n + 30

            behavior calling : (n: Int) -> Result
            let calling (n) = Result(n + 40)

            behavior bind : (n: Int) -> Int | Paid
            let bind (n) = if n > 0 then n else Paid

            behavior triOf : (n: Int) -> Tri
            let triOf (n) = if n > 1 then Kept(n) else if n > 0 then Hidden(n) else Paid

            data CON = Int

            behavior nul : (n: Int) -> CON
            let nul (n) = CON(n)
            """;

    /**
     * A module called what Go reads a directory of as more than a package, with a type called what
     * a file that calls C calls C, and a type called what a case a model keeps is offered as.
     */
    private static final String INTERNAL = """
            module internal exposing ( C, cOf )

            data C = { c: Int }

            behavior cOf : (n: Int) -> C
            let cOf (n) = C { c = n }
            """;

    private static final String HOST = """
            package main

            import (
            	"fmt"
            	"os"

            	"example.com/names"
            	internal_ "example.com/names/internal-"
            	"example.com/names/internal-/behavior/cOf"
            	"example.com/names/m"
            	"example.com/names/m/behavior/bind"
            	nul_ "example.com/names/m/behavior/nul-"
            	CON_ "example.com/names/m/data/declared/CON-"
            	"example.com/names/m/behavior/calling"
            	"example.com/names/m/behavior/countedOf"
            	"example.com/names/m/behavior/twiceOf"
            	main_ "example.com/names/m/behavior/main-"
            	"example.com/names/m/behavior/orderOf"
            	"example.com/names/m/behavior/pick"
            	"example.com/names/m/behavior/pickBound"
            	select_ "example.com/names/m/behavior/select-"
            	"example.com/names/m/behavior/stateOf"
            	"example.com/names/m/behavior/triOf"
            	"example.com/names/m/behavior/useIt"
            	"example.com/names/m/data/declared/Bound"
            	"example.com/names/m/data/declared/Case"
            	"example.com/names/m/data/declared/New"
            	"example.com/names/m/data/declared/NewOrder"
            	"example.com/names/m/data/declared/State"
            	"example.com/names/m/data/declared/Tri"
            	"example.com/names/m/data/declared/UseItBound"
            )

            func made[T any](value T, err error) T {
            	if err != nil {
            		panic(err)
            	}
            	return value
            }

            type doubling struct{}

            func (doubling) Apply(r *names.Run, n int64) (int64, error) {
            	return n * 2, nil
            }

            func main() {
            	library, err := names.Load(os.Args[1])
            	if err != nil {
            		panic(err)
            	}
            	err = library.Run(func(r *names.Run) error {
            		var order m.Order = made(orderOf.Call(r, 1))
            		fmt.Println("fields:", order.Ref__(), order.Cap__(), order.Host__(), order.Encode(),
            			order.Decode(), order.Which(), order.Call(), order.Ref())
            		_, stringer := any(order).(fmt.Stringer)
            		_, anError := any(order).(error)
            		_, goStringer := any(order).(fmt.GoStringer)
            		fmt.Println("read past Go:", order.String_(), order.Error_(), order.GoString_(),
            			stringer, anError, goStringer)
            		// The same names answering other than string implement nothing, and keep them.
            		counted := made(countedOf.Call(r, 3))
            		_, stringer = any(counted).(fmt.Stringer)
            		_, anError = any(counted).(error)
            		_, goStringer = any(counted).(fmt.GoStringer)
            		fmt.Println("read as named:", counted.String(), counted.Error(), counted.GoString(),
            			stringer, anError, goStringer)
            		// A reader keeping its name takes it first, whichever field is declared first.
            		twice := made(twiceOf.Call(r, 5))
            		_, stringer = any(twice).(fmt.Stringer)
            		fmt.Println("read past a name taken:", twice.String__(), twice.String_(), stringer)
            		for _, n := range []int64{0, 1} {
            			switch it := State.Which(made(stateOf.Call(r, n))).(type) {
            			case m.Paid:
            				fmt.Println("state: paid")
            			case m.Unpaid:
            				fmt.Println("state: unpaid", it.Value())
            			}
            		}
            		var newOrder m.NewOrder = made(NewOrder.New(r, 2))
            		var bound m.Bound = made(Bound.New(r, 3))
            		var useItBound m.UseItBound = made(UseItBound.New(r, 4))
            		var aCase m.Case = made(Case.New(r, 5))
            		var aNew m.New = made(New.New(r, 6))
            		fmt.Println("types:", newOrder.Value(), bound.Value(), useItBound.Value(), aCase.Value(),
            			aNew.Value())
            		var using useIt.Bound = useIt.Bind(r, pick.Implement(r, doubling{}))
            		fmt.Println("behaviors:", made(using.Call(r, 7)), made(pickBound.Call(r, 0)),
            			made(select_.Call(r, 0)), made(main_.Call(r, 0)), made(calling.Call(r, 0)).Value())
            		for _, n := range []int64{0, 1} {
            			switch it := made(bind.Call(r, n)).(type) {
            			case bind.ResultInt:
            				fmt.Println("bind:", it.Value)
            			case m.Paid:
            				fmt.Println("bind: paid")
            			}
            		}
            		for _, n := range []int64{0, 1, 2} {
            			switch it := Tri.Which(made(triOf.Call(r, n))).(type) {
            			case m.Paid:
            				fmt.Println("tri: paid")
            			case Tri.Kept:
            				var kept m.Tri = it.Value
            				_ = kept
            				fmt.Println("tri: kept by the model")
            			case m.Kept:
            				fmt.Println("tri: the type called Kept", it.Value())
            			}
            		}
            		var device m.CON = made(CON_.New(r, 11))
            		fmt.Println("devices:", device.Value(), made(nul_.Call(r, 12)).Value())
            		var held internal_.C = made(cOf.Call(r, 9))
            		fmt.Println("internal:", held.C())
            		return nil
            	})
            	if err != nil {
            		panic(err)
            	}
            }
            """;

    private static final HostSuite.Scenario SCENARIO =
            GoHost.HOSTS.scenario(HOST, "example.com/names", NAMES, INTERNAL);

    @Test
    void whatAModelCallsItsOwnIsWrittenAsItSays() throws Exception {
        assertThat(HostSuite.ran(SCENARIO)).isEqualTo("""
                fields: 1 2 3 4 5 6 7 8
                read past Go: s e g false false false
                read as named: 3 true 4 false false false
                read past a name taken: t 5 false
                state: unpaid 0
                state: paid
                types: 2 3 4 5 6
                behaviors: 14 10 20 30 40
                bind: paid
                bind: 1
                tri: paid
                tri: kept by the model
                tri: the type called Kept 2
                devices: 11 12
                internal: 9
                """);
    }

    private static final String SHOP = """
            module shop exposing ( Line, Owed, Settled, quote, charge, lineOf )

            data Line = { sku: String, amount: Int }
            data Owed = Int
            data Settled

            behavior discountFor : (sku: String) -> Int

            behavior quote : (sku: String, count: Int) -> Int
                depends on discountFor
            let quote (sku, count, discountFor) = count - discountFor(sku)

            behavior charge : (paid: Int) -> Owed | Settled
            let charge (paid) = if paid > 0 then Settled else Owed(paid)

            behavior lineOf : (sku: String) -> Line
            let lineOf (sku) = Line { sku = sku, amount = 1 }
            """;

    /** The same module with more declared before, between and after, some called what the binding writes. */
    private static final String SHOP_AND_MORE = """
            module shop exposing ( Result, Line, NewLine, Owed, Settled, OwedOrSettled, Waived,
                                   quote, charge, lineOf, waive, QuoteBound )

            data Result = Int
            data Settled
            data Waived = Int

            behavior waive : (paid: Int) -> Waived | Settled
            let waive (paid) = if paid > 0 then Settled else Waived(paid)

            data Line = { sku: String, amount: Int }
            data NewLine = Int

            behavior lineOf : (sku: String) -> Line
            let lineOf (sku) = Line { sku = sku, amount = 1 }

            behavior charge : (paid: Int) -> Owed | Settled
            let charge (paid) = if paid > 0 then Settled else Owed(paid)

            data Owed = Int
            data OwedOrSettled = Bool

            behavior discountFor : (sku: String) -> Int

            behavior quote : (sku: String, count: Int) -> Int
                depends on discountFor
            let quote (sku, count, discountFor) = count - discountFor(sku)

            data QuoteBound = Int
            """;

    private static final Pattern OFFERED = Pattern.compile(
            "(?m)^(type \\w+(?:\\[[^\\]]*\\])? = .*|func \\w+\\(.*\\{\\n\\treturn .*)$");

    /**
     * What a host is offered for a declaration is of that declaration alone: every type it could
     * name and every function it could call is there, at the same place and of the same type,
     * when the model declares more, in another order.
     */
    @Test
    void whatIsOfferedForADeclarationDoesNotChangeWithWhatElseIsDeclared(@TempDir Path into)
            throws Exception {
        Set<String> alone = offered(GoHost.generated(SoutherBindingTest.compile(
                into.resolve("alone"), SHOP), into.resolve("binding"), "example.com/shop"));
        Set<String> among = offered(GoHost.generated(SoutherBindingTest.compile(
                into.resolve("among"), SHOP_AND_MORE), into.resolve("more"), "example.com/shop"));

        assertThat(alone).anySatisfy(it -> assertThat(it).contains("behavior/charge/souther.go: type Result = "))
                .anySatisfy(it -> assertThat(it).contains("data/declared/Line/souther.go: func New("))
                .anySatisfy(it -> assertThat(it).contains("behavior/quote/souther.go: func Bind("))
                .anySatisfy(it -> assertThat(it).contains("behavior/discountFor/souther.go: func Implement("))
                .anySatisfy(it -> assertThat(it).contains("behavior/discountFor/souther.go: func Examples("));
        assertThat(among).containsAll(alone).hasSizeGreaterThan(alone.size());
    }

    /** Each type and function a host is offered, as its place and how it is written there. */
    private static Set<String> offered(Generated binding) throws IOException {
        Set<String> offered = new TreeSet<>();
        for (Path file : binding.files()) {
            Path place = binding.root().relativize(file);
            if (place.startsWith("internal") || !file.toString().endsWith(".go")) {
                continue;
            }
            Matcher each = OFFERED.matcher(Files.readString(file, StandardCharsets.UTF_8));
            while (each.find()) {
                offered.add(place + ": " + each.group());
            }
        }
        return offered;
    }

    /**
     * Two behaviors whose packages a file system that tells no capital from its small letter would
     * write in one directory are refused wherever the binding is generated, saying both.
     */
    @Test
    void twoNamesOneDirectoryToSomeFileSystemsAreRefusedEverywhere(@TempDir Path into)
            throws Exception {
        // Souther refuses two such names in one module, so the manifest says the second as `other`
        // and is restated to name it `piCk`, as a manifest no compiler checked could.
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( pick, other )

                behavior pick : (n: Int) -> Int
                let pick (n) = n

                behavior other : (n: Int) -> Int
                let other (n) = n
                """);
        BindingInput restated = TestLibrary.restated(library.bindingInput(),
                modules -> modules.stream().map(module -> new Manifest.Module(module.name(),
                        module.behaviors().stream().map(it -> it.name().equals("other")
                                ? new Manifest.Behavior("piCk", it.parameters(), it.answers(), it.call())
                                : it).toList(),
                        module.constructions(), module.injections(), module.values(),
                        module.declarations(), module.lists(), module.functions())).toList());

        assertThatThrownBy(() -> GoHost.generated(restated, into.resolve("binding"), "example.com/m"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("`m.pick`")
                .hasMessageContaining("`m.piCk`")
                .hasMessageContaining("m/behavior");
    }
}
