package souther.bindings.php;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.Shared;
import souther.nativecode.Documents;
import souther.nativecode.NativeCompiler;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a PHP host hands the library is asked of as it was handed, and refused with a
 * {@code TypeError} where it is no value of the type: an argument, a field a value is built with,
 * what an implementation of a behavior returns, and what a function value is called with and what
 * a closure handed over as one returns. A file without {@code strict_types} is where PHP would
 * convert a scalar on the way, so the hosts here declare none: {@code "4"} is not an {@code Int},
 * and neither is {@code 4.0} or {@code true}. Everything a value holds is asked of, the elements of
 * a list in a list among them, and an optional field is named like any other.
 */
class APhpHostIsRefusedWhatItsTypesDoNotHoldTest {

    private static final String MODEL = """
            module admit exposing ( Line, Basket, doubled, summed, nested, asked )

            data Line = { sku: String, quantity: Int }

            data Basket = { lines: List<Line>, note: Option<String> }

            behavior doubled : (n: Int) -> Int
            let doubled (n) = n * 2

            behavior summed : (xs: List<Int>) -> Int
            let summed (xs) = List.fold((acc, x) -> acc + x, 0, xs)

            behavior nested : (rows: List<List<Int>>) -> Int
            let nested (rows) = List.length(rows)

            behavior counted : (n: Int) -> Int

            behavior asked : (n: Int) -> Int
                depends on counted
            let asked (n, counted) = counted(n) + 1
            """;

    private static final String TRIED = """
            function tried(Closure $call): string {
                try {
                    return 'answered ' . var_export($call(), true);
                } catch (ArgumentCountError $refused) {
                    return 'refused: too few';
                } catch (TypeError $refused) {
                    return 'refused: ' . $refused->getMessage();
                }
            }
            """;

    private static final String HOST = """
            <?php

            require $argv[1] . '/vendor/autoload.php';
            require $argv[2] . '/autoload.php';

            use Acme\\Admitting\\Binding;
            use Acme\\Admitting\\Admit\\Behavior;
            use Acme\\Admitting\\Admit\\Data\\Declared;

            %s
            $binding = Binding::load($argv[3]);

            $binding->run(function (): void {
                foreach ([4, '4', 4.0, true] as $n) {
                    echo "doubled ", var_export($n, true), ": ", tried(fn () => Behavior\\Doubled::call($n)), "\\n";
                }
                foreach ([[1, 2], [1, '2'], [1 => 1]] as $xs) {
                    echo "summed ", json_encode($xs), ": ", tried(fn () => Behavior\\Summed::call($xs)), "\\n";
                }
                foreach ([[[1, 2], []], [[1, '2']], [[1], 3]] as $rows) {
                    echo "nested ", json_encode($rows), ": ", tried(fn () => Behavior\\Nested::call($rows)), "\\n";
                }
                echo "line: ", tried(fn () => Declared\\Line::new('a', 2)->getOrThrow()->quantity()), "\\n";
                echo "line of '2': ", tried(fn () => Declared\\Line::new('a', '2')), "\\n";
                $line = Declared\\Line::new('a', 2)->getOrThrow();
                echo "basket: ", tried(fn () => Declared\\Basket::new([$line], null)->getOrThrow()->note()), "\\n";
                echo "basket without a note: ", tried(fn () => Declared\\Basket::new([$line])), "\\n";
                echo "basket of a note 5: ", tried(fn () => Declared\\Basket::new([$line], 5)), "\\n";
            });

            foreach ([3, '3'] as $answer) {
                $counting = Behavior\\Counted::implement(fn ($n) => $answer);
                echo "asked of ", var_export($answer, true), ": ", $binding->run(
                    fn (): string => tried(fn () => Behavior\\Asked::call(1)), $counting), "\\n";
            }
            """.formatted(TRIED);

    private static final HostSuite.Scenario SCENARIO =
            PhpHost.HOSTS.scenario(HOST, "Acme\\Admitting", MODEL);

    private static final String FUNCTION_HOST = """
            <?php

            require $argv[1] . '/vendor/autoload.php';
            require $argv[2] . '/autoload.php';

            use Acme\\Refusing\\Binding;
            use Acme\\Refusing\\M\\Data\\Values;

            %s
            $binding = Binding::load($argv[3]);

            $binding->run(function (): void {
                $bump = Values::bump();
                echo "bump 3: ", tried(fn () => $bump(3)), "\\n";
                echo "bump '3': ", tried(fn () => $bump('3')), "\\n";
                $twice = Values::twice();
                echo "twice of 3: ", tried(fn () => $twice(fn ($x) => 3, 1)), "\\n";
                echo "twice of '3': ", tried(fn () => $twice(fn ($x) => '3', 1)), "\\n";
            });
            """.formatted(TRIED);

    /** The library of {@link Documents#FUNCTIONS}, which no source writes the function values of. */
    private static final Shared<NativeCompiler.Library> FUNCTIONS_LIBRARY =
            Shared.of(into -> Documents.library(Documents.FUNCTIONS, into));

    private static final HostSuite.Scenario FUNCTIONS = PhpHost.HOSTS.scenario(FUNCTION_HOST,
            into -> HostSuite.bound(FUNCTIONS_LIBRARY.get(), "Acme\\Refusing"));

    @Test
    void aValueIsAskedOfAsItWasHandedAndEverythingItHolds() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo("""
                doubled 4: answered 8
                doubled '4': refused: behavior `admit.doubled` was handed other than int for $n
                doubled 4.0: refused: behavior `admit.doubled` was handed other than int for $n
                doubled true: refused: behavior `admit.doubled` was handed other than int for $n
                summed [1,2]: answered 3
                summed [1,"2"]: refused: behavior `admit.summed` was handed other than list<int> for $xs
                summed {"1":1}: refused: behavior `admit.summed` was handed other than list<int> for $xs
                nested [[1,2],[]]: answered 2
                nested [[1,"2"]]: refused: behavior `admit.nested` was handed other than list<list<int>> for $rows
                nested [[1],3]: refused: behavior `admit.nested` was handed other than list<list<int>> for $rows
                line: answered 2
                line of '2': refused: `admit.Line` was handed other than int for $quantity
                basket: answered NULL
                basket without a note: refused: too few
                basket of a note 5: refused: `admit.Basket` was handed other than ?string for $note
                asked of 3: answered 4
                asked of '3': refused: an implementation of admit.counted answered other than int
                """);
    }

    @Test
    void aFunctionValueIsAskedOfWhatItIsCalledWithAndAClosureOfWhatItReturns() throws Exception {
        String said = HostSuite.ran(FUNCTIONS);

        assertThat(said).isEqualTo("""
                bump 3: answered 8
                bump '3': refused: a function value of \\Closure(int): int was handed other than int as its argument 0
                twice of 3: answered 3
                twice of '3': refused: an implementation of a function value of \\Closure(int): int answered other than int
                """);
    }
}
