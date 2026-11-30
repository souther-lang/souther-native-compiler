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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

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

    /**
     * A check that held holds for the protocol it checked and no other: a file generated for
     * another protocol, left under the same namespace, is refused though the binding's own files
     * were loaded and their protocol held. The file here is the binding's own Behaviors and its
     * check as the generator writes them for protocol 16, which is what this generator writes but
     * for the number.
     */
    @Test
    void aCheckThatHeldLetsNoFileOfAnotherProtocolThrough(@TempDir Path into) throws Exception {
        int other = PhpBindings.RUNTIME_PROTOCOL + 1;
        String held = "PROTOCOL_HELD_" + PhpBindings.RUNTIME_PROTOCOL;
        Path root = pair.cash().root();
        Files.writeString(into.resolve("protocol.php"), Files.readString(
                        root.resolve(PhpBindings.PROTOCOL_CHECK), StandardCharsets.UTF_8)
                .replace("!== " + PhpBindings.RUNTIME_PROTOCOL, "!== " + other)
                .replace("version " + PhpBindings.RUNTIME_PROTOCOL, "version " + other)
                .replace(held, "PROTOCOL_HELD_" + other), StandardCharsets.UTF_8);
        Files.writeString(into.resolve("Stale.php"), Files.readString(
                        root.resolve("Pay").resolve("Behaviors.php"), StandardCharsets.UTF_8)
                .replace("final class Behaviors", "final class Stale")
                .replace(held, "PROTOCOL_HELD_" + other)
                .replace("__DIR__ . '/../protocol.php'", "__DIR__ . '/protocol.php'"),
                StandardCharsets.UTF_8);
        Path host = into.resolve("host.php");
        Files.writeString(host, "<?php\n" + pair.requires()
                + "spl_autoload_register(fn (string $class) => $class === 'CashFirst\\\\Pay\\\\Stale'"
                + " ? require '" + into.resolve("Stale.php") + "' : null);\n" + """
                echo 'own: ', class_exists('CashFirst\\Pay\\Behaviors') ? 'declared' : 'refused', "\\n";
                try {
                    class_exists('CashFirst\\Pay\\Stale');
                    echo "another protocol's: declared\\n";
                } catch (\\LogicException $refused) {
                    echo "another protocol's: ",
                        class_exists('CashFirst\\Pay\\Stale', false) ? 'declared' : 'refused', ', ',
                        $refused->getMessage(), "\\n";
                }
                """, StandardCharsets.UTF_8);

        assertThat(Php.ran(List.of(host.toString()))).isEqualTo("own: declared\n"
                + "another protocol's: refused, this binding was generated for version " + other
                + " of what it calls of souther-lang/php-runtime, and the runtime installed is"
                + " version " + PhpBindings.RUNTIME_PROTOCOL + "\n");
    }

    /** The library and both bindings, made once for the class: no test changes them. */
    @TempDir
    static Path built;

    private static Pair pair;

    @BeforeAll
    static void build() throws Exception {
        pair = pair(built);
    }

    /**
     * The binding of the other order is refused by the library before the library is loaded, and
     * again once the binding of its own order loaded it: the library is held to every binding that
     * reaches it, the second as the first.
     */
    @Test
    void aLibraryOfAnotherOrderOfCasesIsRefusedLoadedFirstOrAgain(@TempDir Path into)
            throws Exception {
        Path host = into.resolve("host.php");
        Files.writeString(host, "<?php\n" + pair.requires() + SAID + """
                echo said(fn () => \\CardFirst\\Binding::load($argv[1])), "\\n";
                echo said(fn () => \\CashFirst\\Binding::load($argv[1])), "\\n";
                echo said(fn () => \\CardFirst\\Binding::load($argv[1])), "\\n";
                """, StandardCharsets.UTF_8);

        assertThat(Php.ran(List.of("-d", "ffi.enable=1", host.toString(),
                pair.library().library().toString())))
                .isEqualTo("refused\nloaded\nrefused\n");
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
        Path older = into.resolve("older.so");
        Path other = into.resolve("other.so");
        // Built at once: each is a compiler started for a few lines.
        Process olderBuilt = standIn(source, older, "-DABI=8");
        Process otherBuilt = standIn(source, other, "-DABI=" + ManifestReader.ABI,
                "-DSURFACE_BYTE=0xcd");
        built(olderBuilt);
        built(otherBuilt);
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

    private static Process standIn(Path source, Path library, String... flags) throws Exception {
        List<String> command = new java.util.ArrayList<>(List.of("cc", "-shared", "-fPIC", "-o",
                library.toString()));
        command.addAll(List.of(flags));
        command.add(source.toString());
        return new ProcessBuilder(command).redirectErrorStream(true).start();
    }

    private static void built(Process cc) throws Exception {
        String said = new String(cc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(cc.waitFor()).as("cc said: %s", said).isZero();
    }

    /**
     * Under {@code ffi.enable=preload} the scope holds whichever declarations the preload script
     * declared it by. A scope declared by the other binding's is refused though the library is the
     * one this binding was generated from, and one declared by its own loads.
     */
    @Test
    void aScopeDeclaredByAnotherBindingsDeclarationsIsRefused(@TempDir Path into)
            throws Exception {
        Path library = pair.library().library();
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
                echo said(fn () => \\CashFirst\\Binding::preloaded('theirs')), "\\n";
                echo said(fn () => \\CashFirst\\Binding::preloaded('ours')), "\\n";
                """, StandardCharsets.UTF_8);

        assertThat(Php.ran(List.of("-d", "opcache.enable_cli=1",
                "-d", "opcache.preload=" + preload, "-d", "ffi.enable=preload",
                host.toString(), library.toString()))).isEqualTo("refused\nloaded\n");
    }

    /**
     * A library is one instance however it is reached: through a scope and through its path it is
     * the same library, and the binding over it is the same. A copy of the file is another library,
     * whose arena is its own, though it says the same surface: what tells two apart is the library
     * the loader answered, never a name it was asked for.
     */
    @Test
    void aLibraryIsOneInstanceHoweverItIsReached(@TempDir Path into) throws Exception {
        Path library = pair.library().library();
        Path copy = into.resolve("copy" + library.getFileName());
        Files.copy(library, copy);
        Path preload = into.resolve("preload.php");
        Files.writeString(preload, "<?php\n" + pair.requires()
                + "foreach (['cash' => '" + library + "', 'copy' => '" + copy + "'] as $scope => $at) {\n"
                + "    $header = '" + into + "/' . $scope . '.h';\n"
                + "    file_put_contents($header, \\CashFirst\\Binding::preloadHeader($scope, $at));\n"
                + "    FFI::load($header);\n}\n", StandardCharsets.UTF_8);
        Path host = into.resolve("host.php");
        Files.writeString(host, "<?php\n" + pair.requires() + """
                $byScope = \\CashFirst\\Binding::preloaded('cash');
                $byPath = \\CashFirst\\Binding::load($argv[1]);
                $ofTheCopy = \\CashFirst\\Binding::preloaded('copy');
                echo 'by its scope and by its path: ', $byScope === $byPath ? 'one' : 'two', "\\n";
                echo 'and its copy: ', $ofTheCopy === $byScope ? 'one' : 'two', "\\n";
                """, StandardCharsets.UTF_8);

        assertThat(Php.ran(List.of("-d", "opcache.enable_cli=1",
                "-d", "opcache.preload=" + preload, "-d", "ffi.enable=1",
                host.toString(), library.toString()))).isEqualTo("""
                        by its scope and by its path: one
                        and its copy: two
                        """);
    }

    /**
     * A runtime of another protocol is refused before anything of the binding is declared or calls
     * it, whichever of the binding's classes is reached first: one extending a runtime class, with
     * the runtime's own class declared already, and ones with no parent, which PHP would declare
     * when their file is compiled. Refused, the class is not declared, so reaching it again is
     * refused again, and a host that caught the first refusal has no class to call the runtime
     * through. The runtime here is the one class every protocol keeps, of another version, with a
     * method its binding implements changed.
     */
    @Test
    void aRuntimeOfAnotherProtocolIsRefusedBeforeAnythingIsDeclaredAgainstIt(@TempDir Path into)
            throws Exception {
        Path stub = into.resolve("Binding.php");
        Files.writeString(stub, """
                <?php
                namespace Souther\\Runtime;

                abstract class Binding
                {
                    public const PROTOCOL = 14;

                    abstract public static function session(int $changed): void;
                }
                """, StandardCharsets.UTF_8);
        Path host = into.resolve("host.php");
        Files.writeString(host, "<?php\nrequire '" + stub + "';\nrequire '"
                + pair.cash().root().resolve("autoload.php") + "';\n" + """
                $classes = ['CashFirst\\Binding', 'CashFirst\\Pay\\Payment',
                    'CashFirst\\Pay\\Behaviors'];
                foreach ([...$classes, ...$classes] as $class) {
                    try {
                        class_exists($class);
                        echo "{$class}: declared\\n";
                    } catch (\\LogicException $refused) {
                        // Payment is an interface, which class_exists does not see.
                        $declared = class_exists($class, false) || interface_exists($class, false);
                        echo "{$class}: ", $declared ? 'declared' : 'refused',
                            ", ", $refused->getMessage(), "\\n";
                    }
                }
                """, StandardCharsets.UTF_8);

        String refused = "refused, this binding was generated for version "
                + PhpBindings.RUNTIME_PROTOCOL + " of what it calls of souther-lang/php-runtime,"
                + " and the runtime installed is version 14\n";
        String each = "CashFirst\\Binding: " + refused + "CashFirst\\Pay\\Payment: " + refused
                + "CashFirst\\Pay\\Behaviors: " + refused;
        assertThat(Php.ran(List.of(host.toString()))).isEqualTo(each + each);
    }

    /**
     * The library of the cash-first model, its binding, the binding of the same model with the
     * cases of {@code Payment} the other way about, and what a script requires to reach both. The
     * second binding is generated from the library's manifest with the cases swapped and nothing
     * else: the binding of another order of cases, with the library's own declarations, which no
     * second library is built for.
     */
    private record Pair(TestLibrary library, Generated cash, String requires) {
    }

    private static Pair pair(Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("a"), CASH_FIRST);
        Path manifest = library.library().resolveSibling("souther.json");
        // The cases of Payment the other way about, and nothing else of the manifest.
        JsonMapper json = JsonMapper.builder().build();
        JsonNode read = json.readTree(manifest.toFile());
        for (JsonNode declaration : read.get("modules").get(0).get("declarations")) {
            if (declaration.get("name").stringValue().equals("Payment")) {
                ArrayNode cases = (ArrayNode) declaration.get("cases");
                JsonNode first = cases.remove(0);
                cases.add(first);
            }
        }
        String swapped = json.writeValueAsString(read);
        Path cardFirst = into.resolve("card-first.json");
        Files.writeString(cardFirst, swapped, StandardCharsets.UTF_8);
        Generated cash = LibraryBinding.generated(library, into.resolve("cash"), "CashFirst");
        Generated card = LibraryBinding.generated(cardFirst,
                library.library().resolveSibling("souther.ffi.h"), into.resolve("card"),
                "CardFirst");
        String requires = "require '" + RUNTIME.toAbsolutePath().resolve("vendor")
                .resolve("autoload.php") + "';\nrequire '" + cash.root().resolve("autoload.php")
                + "';\nrequire '" + card.root().resolve("autoload.php") + "';\n";
        return new Pair(library, cash, requires);
    }
}
