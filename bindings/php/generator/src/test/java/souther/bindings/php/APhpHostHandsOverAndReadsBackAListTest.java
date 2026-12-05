package souther.bindings.php;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.Shared;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A PHP host hands the library a list as a PHP list and is handed one back the same way, wherever
 * a list stands: a field it builds a value with and reads back, what a behavior takes and answers,
 * and what a behavior the host implements is handed and answers inside a value.
 *
 * <p>The cart #58 ports is the model: an order's lines, and a priced cart the host prices, which
 * the library reads the lines of. An element is handed over as a value of its type is anywhere
 * else, so an optional element, a list of lists and the empty list need nothing of their own, and
 * an element whose run has ended, or another library's, is refused as it would be on its own.
 */
class APhpHostHandsOverAndReadsBackAListTest {

    private static final String CART = """
            module cart exposing ( OrderLine, Order, PricedCart, Notes, Grid, totalOf, echoed,
                                   checkout, noted )

            data OrderLine = { sku: String, quantity: Int, unitPrice: Int }
                invariant quantity >= 1

            data Order = { lines: List<OrderLine> }

            data PricedCart = { lines: List<OrderLine>, total: Int }
                invariant List.length(lines) >= 1

            data Notes = { said: List<Option<String>> }

            data Grid = { rows: List<List<Int>> }

            partial let sumFrom (acc: Int, xs: List<OrderLine>, i: Int): Int =
                match List.get(i, xs) with
                    | Some x -> sumFrom(acc + x.quantity * x.unitPrice, xs, i + 1)
                    | None -> acc

            behavior totalOf : (order: Order) -> Int
            let totalOf (order) = sumFrom(0, order.lines, 0)

            behavior echoed : (lines: List<OrderLine>) -> List<OrderLine>
            let echoed (lines) = lines

            behavior priceCart : (order: Order) -> PricedCart

            behavior checkout : (order: Order) -> Int
                depends on priceCart
            let checkout (order, priceCart) = {
                let priced = priceCart(order)
                sumFrom(0, priced.lines, 0) * 1000 + priced.total
            }

            behavior countNotes : (lines: List<OrderLine>) -> Int

            behavior noted : (order: Order) -> Int
                depends on countNotes
            let noted (order, countNotes) = countNotes(order.lines)
            """;

    private static final String HOST = """
            <?php
            declare(strict_types=1);

            require $argv[1] . '/vendor/autoload.php';
            require $argv[2] . '/autoload.php';

            use Acme\\Carts\\Binding;
            use Acme\\Carts\\Cart\\Behavior;
            use Acme\\Carts\\Cart\\Data\\Declared;
            use Acme\\Carts\\Cart\\Order;
            use Acme\\Carts\\Cart\\OrderLine;
            use Acme\\Carts\\Cart\\PricedCart;
            use Raoh\\Issue;
            use Raoh\\Result;
            use Souther\\Runtime\\Expired;
            use Souther\\Runtime\\ForeignHandle;

            function issues(Result $result): string {
                return $result->fold(
                    fn ($value) => 'ok',
                    fn ($issues) => implode(' ', array_map(
                        fn (Issue $it) => '[' . ($it->path->toJsonPointer() ?: '/') . ' ' . $it->code . ']',
                        $issues->toArray())));
            }

            /** @param list<OrderLine> $lines */
            function said(array $lines): string {
                return implode(',', array_map(
                    fn (OrderLine $it): string => $it->sku() . ' x' . $it->quantity(), $lines));
            }

            $binding = Binding::load($argv[3]);

            $binding->run(function (): void {
                $apple = Declared\\OrderLine::new('apple', 2, 150)->getOrThrow();
                $pear = Declared\\OrderLine::new('pear', 3, 90)->getOrThrow();
                $order = Declared\\Order::new([$apple, $pear])->getOrThrow();
                $lines = $order->lines();
                echo "lines: ", said($lines), ", a list ", var_export(array_is_list($lines), true), "\\n";
                echo "total: ", Behavior\\TotalOf::call($order), "\\n";
                echo "echoed: ", said(Behavior\\Echoed::call([$pear, $apple, $pear])), "\\n";
                echo "written: ", Declared\\Order::encode($order), "\\n";
                echo "read: ", said(Declared\\Order::decode(Declared\\Order::encode($order))->getOrThrow()->lines()), "\\n";

                $empty = Declared\\Order::new([])->getOrThrow();
                echo "empty: ", var_export($empty->lines(), true), ", total ",
                    Behavior\\TotalOf::call($empty), ", priced ", issues(Declared\\PricedCart::new([], 0)),
                    "\\n";

                $notes = Declared\\Notes::new([null, 'gift wrap', null])->getOrThrow();
                echo "notes: ", var_export($notes->said(), true), " ", Declared\\Notes::encode($notes), "\\n";
                $grid = Declared\\Grid::new([[1, 2], [], [3]])->getOrThrow();
                echo "grid: ", json_encode($grid->rows()), "\\n";

                try {
                    Declared\\Order::new([$apple, 'pear']);
                } catch (TypeError $refused) {
                    echo "not a line: ", $refused::class, "\\n";
                }
                try {
                    Declared\\Order::new([1 => $apple]);
                } catch (InvalidArgumentException $refused) {
                    echo "not a list: ", $refused->getMessage(), "\\n";
                }
            });

            // The host prices the cart, and the library reads the lines of what it answered.
            $pricing = Behavior\\PriceCart::implement(
                fn (Order $order): PricedCart => Declared\\PricedCart::new(
                    array_map(fn (OrderLine $it): OrderLine => Declared\\OrderLine::new($it->sku(),
                        $it->quantity() * 2, $it->unitPrice())->getOrThrow(), $order->lines()),
                    7)->getOrThrow());
            $counting = Behavior\\CountNotes::implement(
                fn (array $lines): int => count($lines) * 10 + strlen(said($lines)));
            echo "checkout: ", $binding->run(fn (): int => Behavior\\Checkout::call(
                Declared\\Order::new([Declared\\OrderLine::new('apple', 1, 150)->getOrThrow()])->getOrThrow()),
                $pricing, $counting), "\\n";
            echo "noted: ", $binding->run(fn (): int => Behavior\\Noted::call(
                Declared\\Order::new([Declared\\OrderLine::new('fig', 1, 1)->getOrThrow()])->getOrThrow()),
                $pricing, $counting), "\\n";

            // An empty cart priced by the host is not a priced cart, and the host is told so.
            echo "unpriced: ", $binding->run(fn (): string => issues(Declared\\PricedCart::new([], 0))), "\\n";

            // A value of an outer run outlives a list of an inner one, and goes in it.
            echo "outer line: ", $binding->run(function () use ($binding): int {
                $apple = Declared\\OrderLine::new('apple', 1, 150)->getOrThrow();
                return $binding->run(fn (): int =>
                    Behavior\\TotalOf::call(Declared\\Order::new([$apple, $apple])->getOrThrow()));
            }), "\\n";

            $kept = $binding->run(fn (): OrderLine => Declared\\OrderLine::new('apple', 1, 150)->getOrThrow());
            try {
                $binding->run(fn () => Declared\\Order::new([$kept]));
            } catch (Expired $expired) {
                echo "expired line: ", $expired->getMessage(), "\\n";
            }
            $again = Binding::load($argv[4]);
            try {
                $binding->run(function () use ($again) {
                    $line = Declared\\OrderLine::new('apple', 1, 150)->getOrThrow();
                    return $again->run(fn () => Declared\\Order::new([$line]));
                });
            } catch (ForeignHandle $foreign) {
                echo "foreign line: ", $foreign->getMessage(), "\\n";
            }
            """;

    private static final String ANSWERED = """
            lines: apple x2,pear x3, a list true
            total: 570
            echoed: pear x3,apple x2,pear x3
            written: {"lines":[{"sku":"apple","quantity":2,"unitPrice":150},{"sku":"pear","quantity":3,"unitPrice":90}]}
            read: apple x2,pear x3
            empty: array (
            ), total 0, priced [/ invariant_violation]
            notes: array (
              0 => NULL,
              1 => 'gift wrap',
              2 => NULL,
            ) {"said":[null,"gift wrap",null]}
            grid: [[1,2],[],[3]]
            not a line: TypeError
            not a list: an array handed to a Souther library as a list has keys other than 0, 1, 2 and on
            checkout: 300007
            noted: 16
            unpriced: [/ invariant_violation]
            outer line: 300
            expired line: a value was used after the run it was made in ended
            foreign line: a value one library made was handed to another
            """;

    /** The library of {@link #CART}, built once for the class: no test changes it. */
    /** The library of {@link #CART}, built into {@code into} if it is not yet built. */
    private static final Shared<TestLibrary> CART_LIBRARY = Shared.of(into -> SoutherBindingTest.compile(into, CART));

    private static final HostSuite.Scenario SCENARIO = PhpHost.HOSTS.scenario(HOST, into -> {
        TestLibrary library = CART_LIBRARY.get();
        // Another library of the same build, which a list one made is foreign to.
        TestLibrary again = library.copiedTo(into.resolve("again"));
        return new HostSuite.Prepared(HostSuite.bound(library, "Acme\\Carts").bindings(),
                List.of(library.library().toString(), again.library().toString()));
    });

    @Test
    void aPhpListCrossesBothWaysWhereverAListStands() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo(ANSWERED);
    }

    /**
     * PHP types a list as an array, and the docblock says what it is a list of, so PHPStan checks
     * the element where PHP cannot.
     */
    @Test
    void aListIsTypedAsAListOfItsElementForPhpStan(@TempDir Path into) throws Exception {
        Generated binding = LibraryBinding.generated(CART_LIBRARY.get(),
                into.resolve("php"), "Acme\\Carts");
        Path cart = binding.root().resolve("Cart");

        Path declared = cart.resolve("Data").resolve("Declared");
        Path behavior = cart.resolve("Behavior");

        assertThat(Files.readString(declared.resolve("Order.php")))
                .contains("@param list<\\Acme\\Carts\\Cart\\OrderLine> $lines")
                .contains("public static function new(array $lines)");
        assertThat(Files.readString(cart.resolve("Order.php")))
                .contains("@return list<\\Acme\\Carts\\Cart\\OrderLine>")
                .contains("public function lines(): array");
        assertThat(Files.readString(cart.resolve("Notes.php")))
                .contains("@return list<?string>");
        assertThat(Files.readString(cart.resolve("Grid.php")))
                .contains("@return list<list<int>>");
        assertThat(Files.readString(behavior.resolve("Echoed.php")))
                .contains("@param list<\\Acme\\Carts\\Cart\\OrderLine> $lines")
                .contains("@return list<\\Acme\\Carts\\Cart\\OrderLine>");
        assertThat(Files.readString(behavior.resolve("CountNotes.php")))
                .contains("callable(list<\\Acme\\Carts\\Cart\\OrderLine>): int");
    }
}
