package souther.bindings.php;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;
import souther.nativecode.ManifestReader;
import souther.nativecode.Php;
import souther.nativecode.Repository;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two libraries whose models differ only in the order of a sum's cases have the same declarations,
 * the same functions under the same names and the same ABI generation, and number the cases
 * otherwise. A binding generated from one loads that one and refuses the other, whether it is the
 * first binding to load the library or the library is loaded already, and refuses an FFI scope
 * declared by the other binding's declarations though the library is its own.
 */
class APhpBindingLoadsOnlyTheSurfaceItWasGeneratedFromTest {

    private static final String CASH_FIRST = """
            module pay exposing ( Cash, Card, Payment, chosen )

            data Cash
            data Card
            data Payment = Cash | Card

            behavior chosen : (n: Int) -> Payment
            let chosen (n) = if n > 0 then Cash else Card
            """;

    private static final String CARD_FIRST = CASH_FIRST.replace("Cash | Card", "Card | Cash");

    private static final Path RUNTIME = Repository.file("bindings", "php", "runtime");

    /** What a host says of each load it makes: loaded, or refused for its surface. */
    private static final String SAID = """
            function said(callable $load): string
            {
                try {
                    $load();
                    return 'loaded';
                } catch (\\Souther\\Runtime\\SurfaceMismatch) {
                    return 'refused';
                }
            }
            """;

    /** Both libraries and their bindings, built once for the class: neither test changes them. */
    @TempDir
    static Path built;

    private static Pair pair;

    @BeforeAll
    static void build() throws Exception {
        pair = pair(built);
    }

    @Test
    void aLibraryOfAnotherOrderOfCasesIsRefusedLoadedFirstOrAgain(@TempDir Path into)
            throws Exception {
        Path host = into.resolve("host.php");
        Files.writeString(host, "<?php\n" + pair.requires() + SAID + """
                // Each file loaded first by the binding generated from the other, then by its own:
                // the library the cash-first binding loaded is held when the card-first one asks.
                echo said(fn () => \\CashFirst\\Binding::load($argv[1])), "\\n";
                echo said(fn () => \\CashFirst\\Binding::load($argv[2])), "\\n";
                echo said(fn () => \\CardFirst\\Binding::load($argv[1])), "\\n";
                echo said(fn () => \\CardFirst\\Binding::load($argv[2])), "\\n";
                """, StandardCharsets.UTF_8);

        assertThat(Php.ran(List.of("-d", "ffi.enable=1", host.toString(),
                pair.cashFirst().library().toString(), pair.cardFirst().library().toString())))
                .isEqualTo("loaded\nrefused\nrefused\nloaded\n");
    }

    /**
     * A stand-in for a library that has none of what a binding calls, only the queries a runtime
     * asks first: the generation it was built with ({@code -DABI}), and the surface each of whose
     * bytes is {@code SURFACE_BYTE} where it says one.
     */
    private static final String STAND_IN = """
            #include <stdint.h>
            uint32_t souther_abi_generation(void) { return ABI; }
            #ifdef SURFACE_BYTE
            void souther_surface_fingerprint(uint8_t *out) {
                for (int at = 0; at < 32; at++) {
                    out[at] = SURFACE_BYTE;
                }
            }
            #endif
            """;

    /**
     * Declaring a library resolves every function the declarations name, so a library without the
     * binding's functions cannot be declared by them. It is refused as what it is all the same: of
     * another generation, or of this one and another surface.
     */
    @Test
    void aLibraryThatCannotBeDeclaredIsRefusedAsWhatItIs(@TempDir Path into) throws Exception {
        Path source = into.resolve("stand-in.c");
        Files.writeString(source, STAND_IN, StandardCharsets.UTF_8);
        Path older = standIn(into, source, "older", "-DABI=8");
        Path other = standIn(into, source, "other", "-DABI=" + ManifestReader.ABI,
                "-DSURFACE_BYTE=0xcd");
        Path host = into.resolve("host.php");
        Files.writeString(host, "<?php\n" + pair.requires() + """
                foreach ([$argv[1], $argv[2]] as $library) {
                    try {
                        \\CashFirst\\Binding::load($library);
                        echo "loaded\\n";
                    } catch (\\Souther\\Runtime\\UnsupportedGeneration) {
                        echo "another generation\\n";
                    } catch (\\Souther\\Runtime\\SurfaceMismatch) {
                        echo "another surface\\n";
                    }
                }
                """, StandardCharsets.UTF_8);

        assertThat(Php.ran(List.of("-d", "ffi.enable=1", host.toString(), older.toString(),
                other.toString()))).isEqualTo("another generation\nanother surface\n");
    }

    private static Path standIn(Path into, Path source, String name, String... flags)
            throws Exception {
        Path library = into.resolve(name + ".so");
        List<String> command = new java.util.ArrayList<>(List.of("cc", "-shared", "-fPIC", "-o",
                library.toString()));
        command.addAll(List.of(flags));
        command.add(source.toString());
        Process cc = new ProcessBuilder(command).redirectErrorStream(true).start();
        String said = new String(cc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(cc.waitFor()).as("cc said: %s", said).isZero();
        return library;
    }

    /**
     * Under {@code ffi.enable=preload} the scope holds whichever declarations the preload script
     * declared it by. A scope declared by the other binding's is refused though the library is the
     * one this binding was generated from, and one declared by its own loads.
     */
    @Test
    void aScopeDeclaredByAnotherBindingsDeclarationsIsRefused(@TempDir Path into)
            throws Exception {
        Path library = pair.cashFirst().library();
        Path theirs = into.resolve("theirs.h");
        Path ours = into.resolve("ours.h");
        Path preload = into.resolve("preload.php");
        Files.writeString(preload, "<?php\n" + pair.requires()
                + "file_put_contents('" + theirs + "', \\CardFirst\\Binding::preloadHeader("
                + "'theirs', '" + library + "'));\n"
                + "file_put_contents('" + ours + "', \\CashFirst\\Binding::preloadHeader("
                + "'ours', '" + library + "'));\n"
                + "FFI::load('" + theirs + "');\nFFI::load('" + ours + "');\n",
                StandardCharsets.UTF_8);
        Path host = into.resolve("host.php");
        Files.writeString(host, "<?php\n" + pair.requires() + SAID + """
                echo said(fn () => \\CashFirst\\Binding::preloaded('theirs', $argv[1])), "\\n";
                echo said(fn () => \\CashFirst\\Binding::preloaded('ours', $argv[1])), "\\n";
                """, StandardCharsets.UTF_8);

        assertThat(Php.ran(List.of("-d", "opcache.enable_cli=1",
                "-d", "opcache.preload=" + preload, "-d", "ffi.enable=preload",
                host.toString(), library.toString()))).isEqualTo("refused\nloaded\n");
    }

    /** The two libraries, each with its binding, and what a script requires to reach both. */
    private record Pair(TestLibrary cashFirst, TestLibrary cardFirst, String requires) {
    }

    private static Pair pair(Path into) throws Exception {
        TestLibrary cashFirst = SoutherBindingTest.compile(into.resolve("a"), CASH_FIRST);
        TestLibrary cardFirst = SoutherBindingTest.compile(into.resolve("b"), CARD_FIRST);
        Path a = into.resolve("a.ffi.h");
        Path b = into.resolve("b.ffi.h");
        cashFirst.bindingInput().declarations().copyTo(a);
        cardFirst.bindingInput().declarations().copyTo(b);
        assertThat(Files.readString(a)).as("the declarations").isEqualTo(Files.readString(b));
        Generated cash = LibraryBinding.generated(cashFirst, into.resolve("cash"), "CashFirst");
        Generated card = LibraryBinding.generated(cardFirst, into.resolve("card"), "CardFirst");
        String requires = "require '" + RUNTIME.toAbsolutePath().resolve("vendor")
                .resolve("autoload.php") + "';\nrequire '" + cash.root().resolve("autoload.php")
                + "';\nrequire '" + card.root().resolve("autoload.php") + "';\n";
        return new Pair(cashFirst, cardFirst, requires);
    }
}
