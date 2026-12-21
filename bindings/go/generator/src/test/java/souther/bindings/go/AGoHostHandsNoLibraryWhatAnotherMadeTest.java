package souther.bindings.go;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Copied;
import souther.nativecode.Documents;
import souther.nativecode.NativeCompiler;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What one library made is an address in its arena, which another library would read as its own.
 * Two libraries built from one program have the same binding and are two runtimes, so a value, a
 * function value or what stands for a behavior that one made is refused where it is handed to the
 * other, before the call is made. Two handles on one file are one runtime.
 */
class AGoHostHandsNoLibraryWhatAnotherMadeTest {

    private static final String SHOP = """
            module shop exposing ( Price, Priced, Maybe, doubled, counted, orNought, twice, quote )

            data Price = Int
                invariant notNegative = value >= 0

            data Priced = { price: Price }

            data Maybe = { price: Price? }

            behavior doubled : (price: Price) -> Int
            let doubled (price) = price.value * 2

            behavior counted : (prices: List<Price>) -> Int
            let counted (prices) = List.length(prices)

            behavior orNought : (it: Maybe) -> Int
            let orNought (it) = match it.price with
                | Some p -> p.value
                | None -> 0

            behavior twice : (n: Int) -> Int
            let twice (n) = n * 2

            behavior discountFor : (sku: String) -> Int

            behavior quote : (sku: String) -> Int
                depends on discountFor
            let quote (sku, discountFor) = 10 - discountFor(sku)
            """;

    private static final String HOST = """
            package main

            import (
            	"errors"
            	"fmt"
            	"os"

            	"example.com/foreignbinding"
            	"example.com/foreignbinding/shop"
            	"example.com/foreignbinding/shop/behavior/counted"
            	"example.com/foreignbinding/shop/behavior/discountFor"
            	"example.com/foreignbinding/shop/behavior/doubled"
            	"example.com/foreignbinding/shop/behavior/orNought"
            	"example.com/foreignbinding/shop/behavior/quote"
            	"example.com/foreignbinding/shop/data/declared/Maybe"
            	"example.com/foreignbinding/shop/data/declared/Price"
            	"example.com/foreignbinding/shop/data/declared/Priced"

            	souther "github.com/souther-lang/souther-native-compiler/bindings/go/runtime"
            )

            func made[T any](value T, err error) T {
            	if err != nil {
            		panic(err)
            	}
            	return value
            }

            type off struct{}

            func (off) Apply(r *foreignbinding.Run, sku string) (int64, error) { return 1, nil }

            func said[T any](value T, err error) string {
            	switch {
            	case errors.Is(err, souther.ErrForeignHandle):
            		return "refused"
            	case err != nil:
            		return "error: " + err.Error()
            	}
            	return fmt.Sprintf("Ok(%v)", value)
            }

            func main() {
            	a := made(foreignbinding.Load(os.Args[1]))
            	b := made(foreignbinding.Load(os.Args[2]))
            	// The same file as a, loaded again.
            	again := made(foreignbinding.Load(os.Args[1]))
            	err := a.Run(func(ra *foreignbinding.Run) error {
            		price := made(Price.New(ra, 3))
            		offA := discountFor.Implement(ra, off{})
            		quoteA := quote.Bind(ra, offA)
            		err := b.Run(func(rb *foreignbinding.Run) error {
            			fmt.Printf("value: %s\\n", said(doubled.Call(rb, price)))
            			fmt.Printf("in a field: %s\\n", said(Priced.New(rb, price)))
            			fmt.Printf("in a list: %s\\n", said(counted.Call(rb, []shop.Price{price})))
            			fmt.Printf("in an optional: %s\\n", said(Maybe.New(rb, souther.Some(price))))
            			none := made(Maybe.New(rb, souther.None[shop.Price]()))
            			fmt.Printf("none: %s\\n", said(orNought.Call(rb, none)))
            			fmt.Printf("bound by a: %s\\n", said(quoteA.Call(rb, "x")))
            			fmt.Printf("bound to a's: %s\\n", said(quote.Bind(rb, offA).Call(rb, "x")))
            			offB := discountFor.Implement(rb, off{})
            			fmt.Printf("bound to b's: %s\\n", said(quote.Bind(rb, offB).Call(rb, "x")))
            			return nil
            		})
            		if err != nil {
            			return err
            		}
            		fmt.Printf("in a: %s\\n", said(doubled.Call(ra, price)))
            		fmt.Printf("another handle on a: %v\\n", errors.Is(again.Run(func(*foreignbinding.Run) error { return nil }), souther.ErrAlreadyRunning))
            		fmt.Printf("bound to a's in a: %s\\n", said(quote.Bind(ra, offA).Call(ra, "x")))
            		return nil
            	})
            	if err != nil {
            		panic(err)
            	}
            }
            """;

    private static final String CALLING = """
            package main

            import (
            	"errors"
            	"fmt"
            	"os"

            	"example.com/foreigncalls"
            	"example.com/foreigncalls/m/data/shape"
            	"example.com/foreigncalls/m/data/values"

            	souther "github.com/souther-lang/souther-native-compiler/bindings/go/runtime"
            )

            func made[T any](value T, err error) T {
            	if err != nil {
            		panic(err)
            	}
            	return value
            }

            func said[T any](value T, err error) string {
            	switch {
            	case errors.Is(err, souther.ErrForeignHandle):
            		return "refused"
            	case err != nil:
            		return "error: " + err.Error()
            	}
            	return fmt.Sprintf("Ok(%v)", value)
            }

            func main() {
            	a := made(foreigncalls.Load(os.Args[1]))
            	b := made(foreigncalls.Load(os.Args[2]))
            	err := a.Run(func(ra *foreigncalls.Run) error {
            		bump := made(values.Bump(ra))
            		err := b.Run(func(rb *foreigncalls.Run) error {
            			twice := made(values.Twice(rb))
            			fmt.Printf("called: %s\\n", said(bump.Call(rb, 1)))
            			fmt.Printf("handed over: %s\\n", said(twice.Call(rb, bump, 1)))
            			hosted := shape.Fn1_Int_Int_Of(func(r *foreigncalls.Run, x int64) (int64, error) { return x + 1, nil })
            			fmt.Printf("a host's: %s\\n", said(twice.Call(rb, hosted, 1)))
            			return nil
            		})
            		if err != nil {
            			return err
            		}
            		fmt.Printf("in a: %s\\n", said(bump.Call(ra, 1)))
            		return nil
            	})
            	if err != nil {
            		panic(err)
            	}
            }
            """;

    private static final HostSuite.Scenario VALUES = GoHost.HOSTS.scenario(HOST, into -> {
        TestLibrary a = SoutherBindingTest.compile(into.resolve("a"), SHOP);
        // Another library of the same build: what one made is held apart from the other.
        TestLibrary b = a.copiedTo(into.resolve("b"));
        return new HostSuite.Prepared(HostSuite.bound(a, "example.com/foreignbinding").bindings(),
                List.of(a.library().toString(), b.library().toString(), a.library().toString()));
    });

    private static final HostSuite.Scenario FUNCTIONS = GoHost.HOSTS.scenario(CALLING, into -> {
        NativeCompiler.Library a = Documents.library(Documents.FUNCTIONS, into.resolve("a"));
        NativeCompiler.Library b = Copied.library(a, into.resolve("b"));
        return new HostSuite.Prepared(HostSuite.bound(a, "example.com/foreigncalls").bindings(),
                List.of(a.library().toString(), b.library().toString()));
    });

    @Test
    void aValueOrABindingAnotherLibraryMadeIsRefusedBeforeTheCall() throws Exception {
        String said = HostSuite.ran(VALUES);

        assertThat(said).isEqualTo("""
                value: refused
                in a field: refused
                in a list: refused
                in an optional: refused
                none: Ok(0)
                bound by a: refused
                bound to a's: refused
                bound to b's: Ok(9)
                in a: Ok(6)
                another handle on a: true
                bound to a's in a: Ok(9)
                """);
    }

    @Test
    void aFunctionValueAnotherLibraryMadeIsRefusedBeforeTheCall() throws Exception {
        String said = HostSuite.ran(FUNCTIONS);

        assertThat(said).isEqualTo("""
                called: refused
                handed over: refused
                a host's: Ok(3)
                in a: Ok(6)
                """);
    }
}
