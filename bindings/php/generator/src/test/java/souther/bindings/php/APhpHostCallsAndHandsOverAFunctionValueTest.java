package souther.bindings.php;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.HostSuite;
import souther.nativecode.Documents;
import souther.nativecode.Generated;
import souther.nativecode.ManifestReader;
import souther.nativecode.NativeCompiler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A PHP host is handed a function value as a {@code Closure}, which it calls with PHP values and
 * which answers one; and hands over a closure of its own where a function value is taken, which
 * the library calls. What the closure throws comes back out of the call into the library that
 * reached it, a computation that ends without a value is thrown as one, and a function value is a
 * value of the run it was handed in, made once for each closure however often it is handed over.
 *
 * <p>The library is built from the document the driver's own tests of function values are held to
 * ({@link Documents#FUNCTIONS}): no source writes every shape of function value a host is handed.
 */
class APhpHostCallsAndHandsOverAFunctionValueTest {

    private static final String HOST = """
            <?php
            declare(strict_types=1);

            require $argv[1] . '/vendor/autoload.php';
            require $argv[2] . '/autoload.php';

            use Acme\\Calling\\Binding;
            use Acme\\Calling\\M\\Values;
            use Souther\\Runtime\\Expired;
            use Souther\\Runtime\\Some;
            use Souther\\Runtime\\SoutherAbort;

            function said(mixed $it): string {
                return match (true) {
                    $it instanceof Some => 'Some(' . said($it->value) . ')',
                    default => var_export($it, true),
                };
            }

            $binding = Binding::load($argv[3]);

            $binding->run(function (): void {
                $bump = Values::bump();
                echo "bump: ", $bump(3), "\\n";
                $twice = Values::twice();
                echo "twice bump: ", $twice($bump, 1), "\\n";
                echo "twice hosted: ", $twice(fn (int $x): int => $x * 3, 2), "\\n";
                try {
                    $twice(function (int $x): int {
                        throw new DomainException("refused {$x}");
                    }, 2);
                } catch (DomainException $thrown) {
                    echo "thrown: ", $thrown->getMessage(), "\\n";
                }
                try {
                    Values::overflow()(1);
                } catch (SoutherAbort $ended) {
                    echo "overflow: ", $ended->status, "\\n";
                }
                echo "pairing: ", json_encode(Values::pairing()(-4)), "\\n";
                $deep = Values::deep();
                foreach ([1, 0, -1] as $x) {
                    echo "deep {$x}: ", said($deep($x)), "\\n";
                }
                $meet = Values::meet();
                echo "meet: ", said($meet([4, 7])), " ", said($meet([4, null])), "\\n";
                echo "lifted: ", Values::lifted()(10)(1), "\\n";

                // One closure handed over again and again in a run is one function value, and the
                // run holds room for it once.
                $same = fn (int $x): int => $x;
                $twice($same, 0);
                $before = memory_get_usage();
                for ($i = 0; $i < 1000; $i++) {
                    $twice($same, $i);
                }
                echo "handed over again: ", memory_get_usage() - $before < 64 * 1024 ? 'held once' : 'held each time', "\\n";
            });

            $kept = $binding->run(fn (): Closure => Values::bump());
            try {
                $binding->run(fn () => $kept(1));
            } catch (Expired $expired) {
                echo "expired: ", $expired->getMessage(), "\\n";
            }
            """;

    /** The library of {@link Documents#FUNCTIONS}, built once for the class: no test changes it. */
    private static NativeCompiler.Library functions;

    /** The library of {@link Documents#FUNCTIONS}, built into {@code into} if it is not yet built. */
    private static synchronized NativeCompiler.Library functions(Path into)
            throws IOException, InterruptedException {
        if (functions == null) {
            functions = Documents.library(Documents.FUNCTIONS, into);
        }
        return functions;
    }

    private static final HostSuite.Scenario SCENARIO = PhpHost.HOSTS.scenario(HOST,
            into -> HostSuite.bound(functions(into.resolve("functions")), "Acme\\Calling"));

    @Test
    void aFunctionValueIsAClosureBothWays() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo("""
                bump: 8
                twice bump: 11
                twice hosted: 18
                thrown: refused 2
                overflow: REQUIRED_FORM_HAS_NO_PLACE
                pairing: [-4,false]
                deep 1: Some(1)
                deep 0: Some(NULL)
                deep -1: NULL
                meet: 7 NULL
                lifted: 11
                handed over again: held once
                expired: a value was used after the run it was made in ended
                """);
    }

    /**
     * A function value is typed as a closure of what it takes and answers, and the library calls a
     * closure PHP hands over through one slot for each function type, made once for the binding.
     */
    @Test
    void aFunctionValueIsTypedAsAClosureOfWhatItTakesAndAnswers(@TempDir Path into)
            throws Exception {
        Generated binding = LibraryBinding.generated(functions(into.resolve("functions")),
                into.resolve("php"), "Acme\\Calling");

        assertThat(Files.readString(binding.root().resolve("M").resolve("Values.php")))
                .contains("@return \\Closure(\\Closure(int): int, int): int",
                        "public static function twice(): \\Closure");
        assertThat(Files.readString(binding.root().resolve("Binding.php")))
                .containsOnlyOnce("new \\Souther\\Runtime\\FunctionSlot($library, "
                        + "'souther" + ManifestReader.ABI + "_m_m_fn_f1_int_int_implementation'")
                // PHP is handed `twice` and never hands one over, so it is only called.
                .doesNotContain("souther" + ManifestReader.ABI + "_m_m_fn_f2_f1_int_int_int_int_implement");
    }
}
