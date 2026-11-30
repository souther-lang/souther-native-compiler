package souther.bindings.php;

import souther.nativecode.Generated;
import souther.bindings.Manifest;
import souther.nativecode.ManifestReader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.nativecode.Documents;
import souther.nativecode.NativeCompiler;
import souther.nativecode.Php;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import souther.nativecode.Repository;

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

    /** Where the runtime package stands, with what Composer installed for it. */
    private static final Path RUNTIME = Repository.file("bindings", "php", "runtime");

    /** The library and its binding, made once for the class: no test changes them. */
    @TempDir
    static Path built;

    private static NativeCompiler.Library shared;

    private static Generated sharedBinding;

    @BeforeAll
    static void build() throws Exception {
        shared = Documents.library(Documents.FUNCTIONS, built.resolve("native"));
        sharedBinding = LibraryBinding.generated(shared, built.resolve("php"), "Acme\\Calling");
    }

    @Test
    void aFunctionValueIsAClosureBothWays(@TempDir Path into) throws Exception {
        NativeCompiler.Library library = shared;
        Generated binding = sharedBinding;
        Path host = into.resolve("host.php");
        Files.writeString(host, HOST, StandardCharsets.UTF_8);

        String said = Php.ran(List.of("-d", "ffi.enable=1", host.toString(),
                RUNTIME.toAbsolutePath().toString(), binding.root().toString(),
                library.library().toString()));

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
        NativeCompiler.Library library = shared;
        Generated binding = sharedBinding;

        assertThat(Files.readString(binding.root().resolve("M").resolve("Values.php")))
                .contains("@return \\Closure(\\Closure(int): int, int): int",
                        "public static function twice(): \\Closure");
        assertThat(Files.readString(binding.root().resolve("Binding.php")))
                .containsOnlyOnce("new \\Souther\\Runtime\\FunctionSlot($library, "
                        + "'souther" + ManifestReader.ABI + "_m_m_fn_f1_int_int_implementation'")
                // PHP is handed `twice` and never hands one over, so it is only called.
                .doesNotContain("souther" + ManifestReader.ABI + "_m_m_fn_f2_f1_int_int_int_int_implement");
        assertThat(Php.compiles(binding.files().stream()
                .filter(file -> file.toString().endsWith(".php")).toList()))
                .allSatisfy((file, compiles) -> assertThat(compiles).as("%s", file).isTrue());
    }
}
