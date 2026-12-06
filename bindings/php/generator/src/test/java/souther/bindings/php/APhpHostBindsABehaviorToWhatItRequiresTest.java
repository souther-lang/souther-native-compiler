package souther.bindings.php;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A PHP host holds a behavior the way the JVM backend's host does: it implements a behavior the
 * model asks a host for as a class extending the one generated for it, binds a behavior requiring
 * it to an instance, and calls {@code call} of what it was handed.
 *
 * <p>What binding one checks is what PHP's types check: a missing implementation is a
 * {@code TypeError} at {@code bind}, and never an {@code UnboundInjection} when the behavior is
 * called. What is bound is what the behavior is called with, each behavior constructed in turn
 * holding its own, as on the JVM: two implementations of one behavior bound at two places answer
 * each at its own place (#72). Nothing is registered, so the value {@code call} answers is the
 * caller's run's, and what the run was handed answers what is called through the behavior's own
 * class.
 */
class APhpHostBindsABehaviorToWhatItRequiresTest {

    private static final String CATALOG = """
            module catalog exposing ( Price, priceOf )

            data Price = Int
                invariant notNegative = value >= 0

            behavior priceOf : (sku: String) -> Price
            """;

    /** A second behavior called `priceOf`, which a composition requires beside the catalog's. */
    private static final String WHOLESALE = """
            module wholesale exposing ( priceOf )

            import catalog ( Price )

            behavior priceOf : (price: Price) -> Int
            """;

    private static final String SHOP = """
            module shop exposing ( Line, quote, total, both, twice, priced : Int, resold : Int,
                                   lineOf )

            import catalog ( Price, priceOf )
            import wholesale

            behavior discountFor : (sku: String) -> Int

            behavior quote : (sku: String, count: Int) -> Int
                depends on priceOf, discountFor
            let quote (sku, count, priceOf, discountFor) =
                priceOf(sku).value * count - discountFor(sku)

            behavior total : (sku: String) -> Int
                depends on quote
            let total (sku, quote) = quote(sku, 2) + 1

            behavior both : (sku: String) -> Int
                depends on quote, priceOf
            let both (sku, quote, priceOf) = quote(sku, 1) + priceOf(sku).value

            behavior twice : (n: Int) -> Int
            let twice (n) = n * 2

            behavior valued : (price: Price) -> Int
            let valued (price) = price.value * 10

            behavior priced = priceOf >-> valued

            behavior resold = catalog.priceOf >-> wholesale.priceOf

            data Line = { sku: String, amount: Int }

            behavior lineOf : (sku: String) -> Line
                depends on priceOf
            let lineOf (sku, priceOf) = Line { sku = sku, amount = priceOf(sku).value }
            """;

    private static final String HOST = """
            <?php
            declare(strict_types=1);

            require $argv[1] . '/vendor/autoload.php';
            require $argv[2] . '/autoload.php';

            use Acme\\Requiring\\Binding;
            use Acme\\Requiring\\Catalog\\Behavior as Catalog;
            use Acme\\Requiring\\Catalog\\Data\\Declared;
            use Acme\\Requiring\\Catalog\\Price;
            use Acme\\Requiring\\Shop\\Behavior as Shop;
            use Acme\\Requiring\\Shop\\Line;
            use Acme\\Requiring\\Wholesale\\Behavior as Wholesale;
            use Souther\\Runtime\\Expired;
            use Souther\\Runtime\\OutsideAnyRun;
            use Souther\\Runtime\\UnboundInjection;

            /** A price list with a dependency of its own, as a container would wire one. */
            final class ListedPrice extends Catalog\\PriceOf\\Behavior
            {
                public function __construct(private readonly int $each)
                {
                }

                public function apply(string $sku): Price
                {
                    return Declared\\Price::new($this->each * strlen($sku))->getOrThrow();
                }
            }

            final class Off extends Shop\\DiscountFor\\Behavior
            {
                public function __construct(private readonly int $by)
                {
                }

                public function apply(string $sku): int
                {
                    return $this->by;
                }
            }

            final class MarkedUp extends Wholesale\\PriceOf\\Behavior
            {
                public function apply(Price $price): int
                {
                    return $price->value() + 1;
                }
            }

            $binding = Binding::load($argv[3]);
            $prices = new ListedPrice(3);
            $quote = Shop\\Quote::bind($prices, new Off(1));

            // A bound behavior is called as a function, or through call.
            echo "quote: ", $binding->run(fn (): int => $quote('ab', 2)), "\\n";
            echo "total: ", $binding->run(fn (): int => Shop\\Total::bind($quote)->call('ab')), "\\n";
            echo "both: ", $binding->run(fn (): int => Shop\\Both::bind($quote, $prices)('ab')), "\\n";
            echo "twice: ", $binding->run(fn (): int => Shop\\Twice::call(4)), "\\n";
            echo "priced: ", $binding->run(fn (): int => Shop\\Priced::bind($prices)('abc')), "\\n";

            // Two requirements of one name, from two modules, taken by their places.
            echo "resold: ", $binding->run(fn (): int =>
                Shop\\Resold::bind(dependency0: $prices, dependency1: new MarkedUp())('ab')), "\\n";

            // What a behavior answers is a value of the caller's run, and refused once the run has
            // ended.
            echo "line: ", $binding->run(function () use ($prices): string {
                $line = Shop\\LineOf::bind($prices)('abc');
                return $line->sku() . ' at ' . $line->amount();
            }), "\\n";
            $kept = $binding->run(fn (): Line => Shop\\LineOf::bind($prices)('abc'));
            try {
                $kept->amount();
            } catch (Expired $expired) {
                echo "line after its run: ", $expired->getMessage(), "\\n";
            }

            // What an implementation answers is a value of the caller's run too.
            echo "held: ", $binding->run(function () use ($prices): int {
                $price = new class ($prices) extends Catalog\\PriceOf\\Behavior {
                    public function __construct(private readonly Catalog\\PriceOf\\Behavior $listed)
                    {
                    }

                    public function apply(string $sku): Price
                    {
                        return $this->listed->apply($sku . $sku);
                    }
                };
                $answered = $price->apply('ab');
                return Shop\\Priced::bind($price)('ab') + $answered->value();
            }), "\\n";

            // What a behavior was bound to is its own: one called through its class is constructed
            // from what the run was handed, and from nothing where the run was handed nothing.
            echo "after: ", $binding->run(function () use ($quote): string {
                $bound = $quote('ab', 1);
                $own = Shop\\Quote::call('ab', 1);
                return "{$bound} then {$own}";
            }, Catalog\\PriceOf::implement(fn (string $sku): Price => Declared\\Price::new(100)->getOrThrow()),
                Shop\\DiscountFor::implement(fn (string $sku): int => 0)), "\\n";
            try {
                $binding->run(function () use ($quote): int {
                    $quote('ab', 1);
                    return Shop\\Quote::call('ab', 1);
                });
            } catch (UnboundInjection $unbound) {
                echo "unbound after: ", $unbound::class, "\\n";
            }

            // An implementation is called in the innermost run, and may call a bound behavior in it.
            $nested = Shop\\Quote::bind($prices, new class ($quote) extends Shop\\DiscountFor\\Behavior {
                public function __construct(private readonly Shop\\Quote\\Bound $inner)
                {
                }

                public function apply(string $sku): int
                {
                    return ($this->inner)($sku, 1);
                }
            });
            echo "nested: ", $binding->run(fn (): int => $nested('ab', 2)), "\\n";

            try {
                Shop\\Quote::bind($prices);
            } catch (TypeError $missing) {
                echo "missing: ", $missing::class, "\\n";
            }
            try {
                Shop\\Quote::bind(new Off(1), $prices);
            } catch (TypeError $wrong) {
                echo "wrong: ", $wrong::class, "\\n";
            }
            // One behavior bound to two implementations at two places: the quote it requires is
            // priced by one and it prices by the other itself, each where it was bound (#72).
            echo "two: ", $binding->run(fn (): int => Shop\\Both::bind($quote, new ListedPrice(5))('a')),
                "\\n";
            echo "two the other way: ", $binding->run(fn (): int =>
                Shop\\Both::bind(Shop\\Quote::bind(new ListedPrice(5), new Off(2)), $prices)('a')), "\\n";
            echo "same twice: ", $binding->run(fn (): int =>
                Shop\\Both::bind(Shop\\Quote::bind($prices, new Off(0)), $prices)('a')), "\\n";

            // A call finds the run it is in: none outside one, and the inner one inside two.
            try {
                Shop\\Twice::call(1);
            } catch (OutsideAnyRun $outside) {
                echo "outside any run: ", $outside::class, "\\n";
            }
            $binding->run(function () use ($binding, $prices): void {
                $inner = $binding->run(fn (): Line => Shop\\LineOf::bind($prices)('abc'));
                try {
                    $inner->amount();
                } catch (Expired $expired) {
                    echo "made in the inner run: ", $expired::class, "\\n";
                }
            });
            """;

    private static final String ANSWERED = """
            quote: 11
            total: 12
            both: 11
            twice: 8
            priced: 90
            resold: 7
            line: abc at 9
            line after its run: a value was used after the run it was made in ended
            held: 132
            after: 5 then 100
            unbound after: Souther\\Runtime\\UnboundInjection
            nested: 7
            missing: ArgumentCountError
            wrong: TypeError
            two: 7
            two the other way: 6
            same twice: 6
            outside any run: Souther\\Runtime\\OutsideAnyRun
            made in the inner run: Souther\\Runtime\\Expired
            """;

    private static final HostSuite.Scenario SCENARIO =
            PhpHost.HOSTS.scenario(HOST, "Acme\\Requiring", CATALOG, WHOLESALE, SHOP);

    @Test
    void aHostBindsABehaviorToClassesImplementingWhatItRequires() throws Exception {
        assertThat(HostSuite.ran(SCENARIO)).isEqualTo(ANSWERED);
    }
}
