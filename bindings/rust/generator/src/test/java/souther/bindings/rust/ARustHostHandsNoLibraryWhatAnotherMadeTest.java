package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Copied;
import souther.nativecode.Documents;
import souther.nativecode.Generated;
import souther.nativecode.NativeCompiler;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What one library made is handed to no computation of another, however it is reached: a value, a
 * value inside another, a list or an optional, a function value, a behavior bound by it, and a
 * behavior bound to an implementation it made. Each is refused before anything reaches the library,
 * as the call's {@code Failure::Foreign}.
 *
 * <p>The types cannot say it. A lifetime says for how long a value is good and not which arena it
 * stands in, and a root run of one library opened inside a root run of another relates the two by
 * lifetimes as two runs of one library are related, so a value of the one is typed as one the other
 * may be handed. Two libraries here are the same model built twice: two files, two runtimes, one
 * binding. Two handles on one of them are one runtime, and what one made the other is handed.
 */
class ARustHostHandsNoLibraryWhatAnotherMadeTest {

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
            use foreign::shop::{self, DiscountFor, DiscountForImplementation, Maybe, Price, Priced, Quote, Twice};
            use foreign::{Failure, HostError, Library, Run};

            struct Off;

            impl DiscountFor for Off {
                fn apply<'run>(&self, _run: &mut Run<'run>, _sku: String) -> Result<i64, HostError> {
                    Ok(1)
                }
            }

            fn said<T: std::fmt::Debug>(called: Result<T, Failure>) -> String {
                match called {
                    Err(Failure::Foreign) => "refused".to_owned(),
                    other => format!("{other:?}"),
                }
            }

            fn main() {
                let mut paths = std::env::args().skip(1);
                // SAFETY: both are the library the binding was generated from, built twice.
                let a = unsafe { Library::load(paths.next().unwrap()) }.expect("a loads");
                let b = unsafe { Library::load(paths.next().unwrap()) }.expect("b loads");
                // SAFETY: the same file as `a`, loaded again.
                let again = unsafe { Library::load(paths.next().unwrap()) }.expect("a loads again");
                let off_a = DiscountForImplementation::new(&a, Off);
                let off_b = DiscountForImplementation::new(&b, Off);
                a.run(|ra| {
                    let price = Price::new(ra, 3).unwrap().into_result().unwrap();
                    b.run(|rb| {
                        println!("value: {}", said(shop::doubled(rb, price)));
                        println!("in a field: {}", said(Priced::new(rb, price).map(|_| ())));
                        println!("in a list: {}", said(shop::counted(rb, &[price])));
                        println!("in an optional: {}", said(Maybe::new(rb, Some(price)).map(|_| ())));
                        let none = Maybe::new(rb, None).unwrap().into_result().unwrap();
                        println!("none: {}", said(shop::orNought(rb, none)));
                        println!("bound by a: {}", said(Twice::new(&a).call(rb, 1)));
                        println!("bound to a's: {}", said(Quote::bind(&b, &off_a).call(rb, "x")));
                        println!("bound to b's: {}", said(Quote::bind(&b, &off_b).call(rb, "x")));
                    })
                    .unwrap();
                    println!("in a: {}", said(shop::doubled(ra, price)));
                    println!("another handle on a: {}", said(Twice::new(&again).call(ra, 2)));
                    println!("bound to a's in a: {}", said(Quote::bind(&again, &off_a).call(ra, "x")));
                })
                .unwrap();
            }
            """;

    private static final String CALLING = """
            use foreign_calling::m::{self, FnIntToInt};
            use foreign_calling::{Failure, Library};

            fn said<T: std::fmt::Debug>(called: Result<T, Failure>) -> String {
                match called {
                    Err(Failure::Foreign) => "refused".to_owned(),
                    other => format!("{other:?}"),
                }
            }

            fn main() {
                let mut paths = std::env::args().skip(1);
                // SAFETY: both are the library the binding was generated from, built twice.
                let a = unsafe { Library::load(paths.next().unwrap()) }.expect("a loads");
                let b = unsafe { Library::load(paths.next().unwrap()) }.expect("b loads");
                a.run(|ra| {
                    let bump = m::bump(ra).unwrap();
                    b.run(|rb| {
                        let twice = m::twice(rb).unwrap();
                        println!("called: {}", said(bump.call(rb, 1)));
                        println!("handed over: {}", said(twice.call(rb, bump.clone(), 1)));
                        let hosted = FnIntToInt::host(|_, x| Ok(x + 1));
                        println!("a host's: {}", said(twice.call(rb, hosted, 1)));
                    })
                    .unwrap();
                    println!("in a: {}", said(bump.call(ra, 1)));
                })
                .unwrap();
            }
            """;

    /**
     * A host reading the address out of a function value, over the crate {@code crate}. It must
     * not build.
     */
    private static String reading(String crate) {
        return """
                use %1$s::m::{self, FnIntToInt};
                use %1$s::Library;

                fn main() {
                    let path = std::env::args().nth(1).unwrap();
                    // SAFETY: the library the binding was generated from.
                    let library = unsafe { Library::load(path) }.unwrap();
                    library.run(|run| {
                        let bump: FnIntToInt<'_> = m::bump(run).unwrap();
                        let FnIntToInt(_held) = bump;
                    }).unwrap();
                }
                """.formatted(crate.replace('-', '_'));
    }

    /**
     * A host putting the address of one function type into another, over the crate {@code crate}.
     * It must not build.
     */
    private static String putting(String crate) {
        return """
                use %1$s::m::{self, FnIntToInt, FnIntToFnIntToInt};
                use %1$s::Library;

                fn main() {
                    let path = std::env::args().nth(1).unwrap();
                    // SAFETY: the library the binding was generated from.
                    let library = unsafe { Library::load(path) }.unwrap();
                    library.run(|run| {
                        let bump: FnIntToInt<'_> = m::bump(run).unwrap();
                        let _ = FnIntToFnIntToInt(bump.0);
                    }).unwrap();
                }
                """.formatted(crate.replace('-', '_'));
    }

    /** The library of {@link Documents#FUNCTIONS}, built once for the class: no host changes it. */
    private static NativeCompiler.Library functions;

    /** The library of {@link Documents#FUNCTIONS}, built into {@code into} if it is not yet built. */
    private static synchronized NativeCompiler.Library functions(Path into)
            throws IOException, InterruptedException {
        if (functions == null) {
            functions = Documents.library(Documents.FUNCTIONS, into);
        }
        return functions;
    }

    private static final HostSuite.Scenario VALUES = RustHost.HOSTS.scenario(HOST, into -> {
        TestLibrary a = SoutherBindingTest.compile(into.resolve("a"), SHOP);
        // Another library of the same build: what one made is held apart from the other.
        TestLibrary b = a.copiedTo(into.resolve("b"));
        return new HostSuite.Prepared(List.of(new HostSuite.Bound(a.bindingInput(), "foreign")),
                List.of(a.library().toString(), b.library().toString(), a.library().toString()));
    });

    private static final HostSuite.Scenario FUNCTION_VALUES = RustHost.HOSTS.scenario(CALLING,
            into -> {
                NativeCompiler.Library a = functions(into.resolve("functions"));
                NativeCompiler.Library b = Copied.library(a, into.resolve("b"));
                HostSuite.Prepared bound = HostSuite.bound(a, "foreign-calling");
                return new HostSuite.Prepared(bound.bindings(),
                        List.of(a.library().toString(), b.library().toString()));
            });

    /**
     * The host of {@link #reading} without the reach into the value, which builds: the names it
     * uses exist, so what is refused there is the reach and not a name.
     */
    private static final HostSuite.Scenario READING_NAMES = RustHost.HOSTS.scenario(
            reading("reading").replace("let FnIntToInt(_held) = bump;", "let _ = &bump;"),
            into -> HostSuite.bound(functions(into.resolve("functions")), "reading"));

    /** The host of {@link #putting} without the reach into the value, which builds. */
    private static final HostSuite.Scenario PUTTING_NAMES = RustHost.HOSTS.scenario(
            putting("putting")
                    .replace("use putting::m::{self, FnIntToInt, FnIntToFnIntToInt};",
                            "use putting::m::{self, FnIntToInt};")
                    .replace("let _ = FnIntToFnIntToInt(bump.0);", "let _ = &bump;"),
            into -> HostSuite.bound(functions(into.resolve("functions")), "putting"));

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
                another handle on a: Ok(4)
                bound to a's in a: Ok(9)
                """);
    }

    @Test
    void aFunctionValueAnotherLibraryMadeIsRefusedBeforeTheCall() throws Exception {
        String said = HostSuite.ran(FUNCTION_VALUES);

        assertThat(said).isEqualTo("""
                called: refused
                handed over: refused
                a host's: Ok(3)
                in a: Ok(6)
                """);
    }

    /**
     * A function value the library made cannot be put under another function type. What the
     * library answered is one address, and the code it holds first is of the type it was made
     * for: a call through another type's function would run that code with words it does not
     * take. The address is therefore held where only the library's own conversions reach it, and
     * what a caller sees of a function value is a type of its own, made by the library or from a
     * function of the host's.
     *
     * <p>Two host programs, one for each way to reach it: reading the address out of one type, and
     * putting one into another. Each is refused for that reason and not for a name that is not
     * there, which the reason each names holds them to; the same programs built against a crate that
     * had the address public are the ones this test exists to refuse.
     */
    @Test
    void aFunctionValueCannotBeUnderAnotherFunctionType(@TempDir Path into) throws Exception {
        HostSuite.ran(READING_NAMES);
        HostSuite.ran(PUTTING_NAMES);

        NativeCompiler.Library library = functions(into.resolve("functions"));
        Generated binding = RustHost.generated(library, into.resolve("binding"), "calling");
        assertThat(RustHost.refused(into, binding, "calling", reading("calling")))
                .contains("private fields");
        assertThat(RustHost.refused(into, binding, "calling", putting("calling")))
                .contains("field `0` of struct `FnIntToInt` is private");
    }
}
