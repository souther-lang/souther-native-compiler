package souther.bindings.php;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.Shared;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;
import souther.nativecode.Php;
import souther.nativecode.Repository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A PHP application calls a library through the binding generated for it, and never through FFI
 * itself: it builds values, calls behaviors, reads the answer's fields and case, reads external
 * JSON and writes a value back, implements a behavior the model asks a host for, and is refused
 * where it holds a value past its run.
 */
class APhpHostCallsALibraryThroughItsBindingTest {

    private static final String SHOP = """
            module shop exposing ( Money, Line, Order, Free, Paid, Owed, Settled, Outcome,
                                   settle, owing, stillOwing : Int, charge, chargedFree, discounted,
                                   squared, standardPrice, quantityOf, flaggedOf, labelOf,
                                   doubledQuantity )

            data Money = Int
                invariant notNegative = value >= 0

            data Line = { price: Money, quantity: Int, note: String? }
                invariant some = quantity > 0

            data Order = { line: Line, placed: Bool }

            data Free
            data Paid = { amount: Money }
            data Waived = { reason: String }
            data Owed = { amount: Money, overdue: Bool }
            data Settled = Free | Paid | Waived
            data Outcome = Settled | Owed

            behavior settle : (line: Line, paid: Int) -> Outcome
            let settle (line, paid) = {
                let due = line.price.value * line.quantity
                if due == 0 then Free
                else if paid >= due then Paid { amount = Money(due) }
                else Owed { amount = Money(due - paid), overdue = paid == 0 }
            }

            behavior owing : (outcome: Outcome) -> Int
            let owing (outcome) = match outcome with
                | Owed as o -> o.amount.value
                | Settled -> 0

            behavior stillOwing = settle >-> owing

            behavior charge : (paid: Int) -> Owed | Settled
            let charge (paid) =
                if paid > 1 then Waived { reason = "goodwill" }
                else if paid > 0 then Free
                else Owed { amount = Money(1), overdue = true }

            behavior chooseCharge : (paid: Int) -> Owed | Settled

            behavior chargedFree : (paid: Int) -> Bool
                depends on chooseCharge
            let chargedFree (paid, chooseCharge) = match chooseCharge(paid) with
                | Free -> true
                | Paid -> false
                | Waived -> false
                | Owed -> false

            behavior discountFor : (line: Line) -> Int

            behavior discounted : (line: Line) -> Int
                depends on discountFor
            let discounted (line, discountFor) = line.price.value * line.quantity - discountFor(line)

            behavior squared : (n: Int) -> Int
            let squared (n) = n * n

            let standardPrice = Money(3)

            behavior quantityOf : (paid: Int) -> Int | Free
            let quantityOf (paid) = if paid > 0 then paid else Free

            behavior flaggedOf : (paid: Int) -> Bool | Free
            let flaggedOf (paid) = if paid > 0 then paid > 1 else Free

            behavior labelOf : (paid: Int) -> String | Free
            let labelOf (paid) = if paid > 0 then "paid" else Free

            behavior chooseQuantity : (paid: Int) -> Int | Free

            behavior doubledQuantity : (paid: Int) -> Int
                depends on chooseQuantity
            let doubledQuantity (paid, chooseQuantity) = match chooseQuantity(paid) with
                | Int as n -> n * 2
                | Free -> -1
            """;

    private static final String HOST = """
            <?php
            declare(strict_types=1);

            require $argv[1] . '/vendor/autoload.php';
            require $argv[2] . '/autoload.php';

            use Acme\\Billing\\Binding;
            use Acme\\Billing\\Shop\\Behavior;
            use Acme\\Billing\\Shop\\Data\\Declared;
            use Acme\\Billing\\Shop\\Data\\Values;
            use Acme\\Billing\\Shop\\Free;
            use Acme\\Billing\\Shop\\Line;
            use Acme\\Billing\\Shop\\Money;
            use Acme\\Billing\\Shop\\Outcome;
            use Acme\\Billing\\Shop\\Owed;
            use Acme\\Billing\\Shop\\Settled;
            use Raoh\\Issue;
            use Raoh\\Result;
            use Souther\\Runtime\\Expired;
            use Souther\\Runtime\\ForeignHandle;
            use Souther\\Runtime\\OutsideAnyRun;
            use Souther\\Runtime\\RunOnAnotherFiber;
            use Souther\\Runtime\\SoutherAbort;
            use Souther\\Runtime\\UnboundInjection;

            function issues(Result $result): string {
                return $result->fold(
                    fn ($value) => 'ok',
                    fn ($issues) => implode(' ', array_map(
                        fn (Issue $it) => '[' . ($it->path->toJsonPointer() ?: '/') . ' ' . $it->code . ']',
                        $issues->toArray())));
            }

            $binding = Binding::load($argv[3]);

            $binding->run(function (): void {
                $money = Declared\\Money::new(3)->getOrThrow();
                echo "money: ", $money->value(), ", standard ", Values::standardPrice()->value(), "\\n";
                echo "below: ", issues(Declared\\Money::new(-1)), "\\n";
                echo "none: ", issues(Declared\\Line::new($money, 0, null)), "\\n";

                $line = Declared\\Line::new($money, 2, 'gift wrap')->getOrThrow();
                echo "line: ", $line->quantity(), " at ", $line->price()->value(), ", ", $line->note(), "\\n";
                echo "bare: ", var_export(Declared\\Line::new($money, 2, null)->getOrThrow()->note(), true), "\\n";
                echo "written: ", Declared\\Line::encode($line), "\\n";

                $owed = Behavior\\Settle::call($line, 2);
                echo "owed: ", $owed::class, ", amount ", $owed->amount()->value(),
                    ", overdue ", var_export($owed->overdue(), true),
                    ", an outcome ", var_export($owed instanceof Outcome, true),
                    ", settled ", var_export($owed instanceof Settled, true), "\\n";
                $paid = Behavior\\Settle::call($line, 6);
                echo "paid: ", $paid::class, ", settled ", var_export($paid instanceof Settled, true),
                    ", an outcome ", var_export($paid instanceof Outcome, true), "\\n";
                echo "owing: ", Behavior\\Owing::call($owed), " and ", Behavior\\Owing::call($paid), "\\n";
                echo "still owing: ", Behavior\\StillOwing::call(input1: 2, input0: $line), "\\n";

                $owes = Behavior\\Charge::call(0);
                $free = Behavior\\Charge::call(1);
                $waived = Behavior\\Charge::call(2);
                echo "charged: ", $owes::class, " ", $owes->amount()->value(), ", ", $free::class,
                    ", ", $waived::class, " settled ", var_export($waived instanceof Settled, true), "\\n";

                $said = Declared\\Outcome::encode($owed);
                echo "outcome: ", $said, "\\n";
                $read = Declared\\Outcome::decode($said)->getOrThrow();
                echo "read back: ", $read::class, ", amount ", $read->amount()->value(), "\\n";
                echo "free: ", Declared\\Free::encode(Declared\\Free::new()->getOrThrow()), "\\n";

                echo "order: ", issues(Declared\\Order::decode('{"line": {"price": 4, "quantity": 5}, "placed": true}')), "\\n";
                echo "nested: ", issues(Declared\\Order::decode('{"line": {"price": -1, "quantity": 5}, "placed": true}')), "\\n";
                echo "not json: ", issues(Declared\\Line::decode('{"price"')), "\\n";

                $composed = Declared\\Line::new($money, 1, "cafe\\u{0301}")->getOrThrow()->note();
                echo "normalized: ", bin2hex($composed), "\\n";

                $none = Behavior\\QuantityOf::call(0);
                echo "quantity: ", var_export(Behavior\\QuantityOf::call(5), true), ", ", $none::class,
                    ", ", var_export(Behavior\\FlaggedOf::call(2), true), " ",
                    var_export(Behavior\\FlaggedOf::call(1), true), ", ",
                    var_export(Behavior\\LabelOf::call(1), true), ", ", Behavior\\LabelOf::call(0)::class, "\\n";

                try {
                    Behavior\\Squared::call(4000000000);
                } catch (SoutherAbort $abort) {
                    echo "aborted: ", $abort->status, "\\n";
                }
                try {
                    Behavior\\Discounted::call($line);
                } catch (UnboundInjection $unbound) {
                    echo "unbound: ", $unbound::class, "\\n";
                }
            });

            $discounts = Behavior\\DiscountFor::implement(fn (Line $line): int => $line->quantity());
            echo "discounted: ", $binding->run(
                fn (): int => Behavior\\Discounted::call(Declared\\Line::new(Declared\\Money::new(3)->getOrThrow(), 2, null)->getOrThrow()),
                $discounts), "\\n";

            $charging = Behavior\\ChooseCharge::implement(fn (int $paid): Owed|Settled =>
                $paid > 0 ? Declared\\Free::new()->getOrThrow()
                    : Declared\\Owed::new(Declared\\Money::new(1)->getOrThrow(), true)->getOrThrow());
            echo "charged free: ", var_export($binding->run(
                fn (): bool => Behavior\\ChargedFree::call(1), $charging), true),
                " and ", var_export($binding->run(
                fn (): bool => Behavior\\ChargedFree::call(0), $charging), true), "\\n";

            $quantities = Behavior\\ChooseQuantity::implement(fn (int $paid): int|Free =>
                $paid > 0 ? $paid + 1 : Declared\\Free::new()->getOrThrow());
            echo "doubled quantity: ", $binding->run(
                fn (): int => Behavior\\DoubledQuantity::call(3), $quantities), " and ", $binding->run(
                fn (): int => Behavior\\DoubledQuantity::call(0), $quantities), "\\n";

            $down = new LogicException('the price list is down');
            try {
                $binding->run(
                    fn (): int => Behavior\\Discounted::call(Declared\\Line::new(Declared\\Money::new(3)->getOrThrow(), 2, null)->getOrThrow()),
                    Behavior\\DiscountFor::implement(function (Line $line) use ($down): int {
                        throw $down;
                    }));
            } catch (LogicException $caught) {
                echo "thrown: ", $caught === $down ? 'the same one' : 'another', "\\n";
            }

            echo "nested runs: ", $binding->run(function () use ($binding): int {
                $money = Declared\\Money::new(5)->getOrThrow();
                return $binding->run(fn (): int =>
                    Behavior\\Owing::call(Behavior\\Settle::call(Declared\\Line::new($money, 1, null)->getOrThrow(), 1)));
            }), "\\n";

            // A fiber suspended inside a run holds the library's runs until it ends them: another
            // fiber's run on top would be ended in some other order.
            $first = new Fiber(fn () => $binding->run(function (): int {
                $money = Declared\\Money::new(6)->getOrThrow();
                $handed = Fiber::suspend($money);
                return $money->value() + $handed;
            }));
            $suspended = $first->start();
            $second = new Fiber(fn () => $binding->run(fn (): int => 1));
            try {
                $second->start();
            } catch (RunOnAnotherFiber $refused) {
                echo "second fiber: ", $refused::class, "\\n";
            }
            try {
                (new Fiber(fn () => $suspended->value()))->start();
            } catch (RunOnAnotherFiber $refused) {
                echo "value on another fiber: ", $refused::class, "\\n";
            }
            // A run going on another fiber is not one a call here is in.
            try {
                (new Fiber(fn () => Declared\\Money::new(1)))->start();
            } catch (OutsideAnyRun $outside) {
                echo "call on another fiber: ", $outside::class, "\\n";
            }
            $first->resume(1);
            echo "first fiber: ", $first->getReturn(), ", then ",
                $binding->run(fn (): int => Declared\\Money::new(2)->getOrThrow()->value()),
                "\\n";

            $kept = $binding->run(fn (): Money => Declared\\Money::new(5)->getOrThrow());
            try {
                $kept->value();
            } catch (Expired $expired) {
                echo "expired: ", $expired->getMessage(), "\\n";
            }
            $again = Binding::load($argv[4]);
            try {
                $binding->run(function () use ($again) {
                    $money = Declared\\Money::new(3)->getOrThrow();
                    return $again->run(fn () => Declared\\Line::new($money, 1, null));
                });
            } catch (ForeignHandle $foreign) {
                echo "foreign: ", $foreign->getMessage(), "\\n";
            }
            echo "one binding: ", var_export(Binding::load($argv[3]) === $binding, true), "\\n";
            $linked = dirname($argv[4]) . '/linked-' . basename($argv[3]);
            link($argv[3], $linked);
            echo "one file: ", var_export(Binding::load($linked) === $binding, true), "\\n";

            // A field read out of an outer value is a value the outer one holds, which lives as long,
            // whichever run it was read in.
            $binding->run(function () use ($binding): void {
                $line = Declared\\Line::new(Declared\\Money::new(3)->getOrThrow(), 1, null)->getOrThrow();
                $price = $binding->run(fn (): Money => $line->price());
                echo "read in inner: still ", $price->value(), "\\n";
            });

            try {
                Declared\\Money::new(1);
            } catch (OutsideAnyRun $outside) {
                echo "outside any run: ", $outside::class, "\\n";
            }

            // A body that leaves a scope of its own open has the run's scope refused when the run
            // ends, and an error handler that throws for the warning that raises takes neither the
            // body's value nor what the body threw.
            $told = [];
            set_error_handler(function (int $level, string $message) use (&$told): bool {
                $told[] = $message;
                throw new ErrorException($message, 0, $level);
            });
            $ffi = $binding->library()->ffi();
            echo "left open: ", $binding->run(function () use ($ffi): int {
                $ffi->souther_scope_open();
                return 5;
            }), ", ";
            $broken = new LogicException('the body broke');
            try {
                $binding->run(function () use ($ffi, $broken): void {
                    $ffi->souther_scope_open();
                    throw $broken;
                });
            } catch (LogicException $caught) {
                echo $caught === $broken ? 'the same one' : 'another';
            }
            restore_error_handler();
            echo ", told ", count($told), ": ", $told[0], "\\n";
            """;

    private static final String ANSWERED = """
            money: 3, standard 3
            below: [/ out_of_range]
            none: [/ invariant_violation]
            line: 2 at 3, gift wrap
            bare: NULL
            written: {"price":3,"quantity":2,"note":"gift wrap"}
            owed: Acme\\Billing\\Shop\\Owed, amount 4, overdue false, an outcome true, settled false
            paid: Acme\\Billing\\Shop\\Paid, settled true, an outcome true
            owing: 4 and 0
            still owing: 4
            charged: Acme\\Billing\\Shop\\Owed 1, Acme\\Billing\\Shop\\Free, Acme\\Billing\\Shop\\Data\\Declared\\Settled\\Kept settled true
            outcome: {"type":"Owed","amount":4,"overdue":false}
            read back: Acme\\Billing\\Shop\\Owed, amount 4
            free: {}
            order: ok
            nested: [/line/price out_of_range]
            not json: [/ invalid_format]
            normalized: 636166c3a9
            quantity: 5, Acme\\Billing\\Shop\\Free, true false, 'paid', Acme\\Billing\\Shop\\Free
            aborted: REQUIRED_FORM_HAS_NO_PLACE
            unbound: Souther\\Runtime\\UnboundInjection
            discounted: 4
            charged free: true and false
            doubled quantity: 8 and -1
            thrown: the same one
            nested runs: 4
            second fiber: Souther\\Runtime\\RunOnAnotherFiber
            value on another fiber: Souther\\Runtime\\RunOnAnotherFiber
            call on another fiber: Souther\\Runtime\\OutsideAnyRun
            first fiber: 7, then 2
            expired: a value was used after the run it was made in ended
            foreign: a value one library made was handed to another
            one binding: true
            one file: true
            read in inner: still 3
            outside any run: Souther\\Runtime\\OutsideAnyRun
            left open: 5, the same one, told 2: ending a Souther run: the library refused to close the innermost scope this runtime opened
            """;

    /** Where the runtime package stands, with what Composer installed for it. */
    private static final Path RUNTIME = Repository.file("bindings", "php", "runtime");

    /** The library of {@link #SHOP}, built once for the class: no test changes it. */
    /** The library of {@link #SHOP}, built into {@code into} if it is not yet built. */
    private static final Shared<TestLibrary> SHOP_LIBRARY = Shared.of(into -> SoutherBindingTest.compile(into, SHOP));

    private static final HostSuite.Scenario SCENARIO = PhpHost.HOSTS.scenario(HOST, into -> {
        TestLibrary library = SHOP_LIBRARY.get();
        // A copy of the library's file, which is a second library to PHP: one loaded from
        // another file, with an arena of its own.
        Path again = into.resolve("again").resolve(library.library().getFileName());
        Files.createDirectories(again.getParent());
        Files.copy(library.library(), again);
        return new HostSuite.Prepared(HostSuite.bound(library, "Acme\\Billing").bindings(),
                List.of(library.library().toString(), again.toString()));
    });

    @Test
    void aPhpApplicationUsesTheModelThroughItsGeneratedBinding() throws Exception {
        assertThat(RUNTIME.resolve("vendor").resolve("autoload.php"))
                .as("the dependencies of %s, which the build installs with Composer before the"
                        + " tests", RUNTIME)
                .exists();

        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo(ANSWERED);
    }

    /**
     * Under {@code ffi.enable=preload} a request cannot declare a library, so a preload script
     * declares it from what {@code Binding::preloadHeader} writes, and a request asks for it by the
     * scope and the library's path: the same library a load of that file would be.
     */
    @Test
    void aPreloadedLibraryIsCalledAsALoadedOneIs(@TempDir Path into) throws Exception {
        TestLibrary library = SHOP_LIBRARY.get();
        Generated binding = LibraryBinding.generated(library, into.resolve("php"), "Acme\\Billing");
        String requires = "require '" + RUNTIME.toAbsolutePath().resolve("vendor")
                .resolve("autoload.php") + "';\nrequire '" + binding.root().resolve("autoload.php")
                + "';\n";
        Path header = into.resolve("preloaded.h");
        Path preload = into.resolve("preload.php");
        Files.writeString(preload, "<?php\n" + requires
                + "file_put_contents('" + header + "', \\Acme\\Billing\\Binding::preloadHeader("
                + "'souther_shop', '" + library.library() + "'));\n"
                + "FFI::load('" + header + "');\n", StandardCharsets.UTF_8);
        Path host = into.resolve("host.php");
        Files.writeString(host, "<?php\n" + requires + """
                use Acme\\Billing\\Binding;
                use Acme\\Billing\\Shop\\Behavior;
                use Acme\\Billing\\Shop\\Data\\Declared;

                $binding = Binding::preloaded('souther_shop');
                echo $binding->run(fn (): int => Behavior\\Owing::call(Behavior\\Settle::call(
                    Declared\\Line::new(Declared\\Money::new(3)->getOrThrow(), 2, null)->getOrThrow(), 2))), "\\n";
                """, StandardCharsets.UTF_8);

        assertThat(Php.ran(List.of("-d", "opcache.enable_cli=1",
                "-d", "opcache.preload=" + preload, "-d", "ffi.enable=preload",
                host.toString(), library.library().toString()))).isEqualTo("4\n");
    }
}
