package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.compiler.io.Place;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The command line builds what a host is handed, a library and the bindings of it, as the API does
 * and through it: an application needs no Java of its own to build what it runs.
 *
 * <p>A command is one output, read before anything is built: an option of the other output, or
 * one qualifying a binding that was not asked for, is a command refused and not a build half done.
 * A binding is asked for with {@code --binding}: one of the catalog by its id, and one of someone
 * else's by its coordinate and digest or its path; what the standard generators write is held to the
 * launcher's tests, which run their jars.
 */
class TheCommandLineBuildsALibraryAndItsBindingTest {

    private static final String MONEY = """
            module shop.money exposing ( Money )

            data Money = Int
                invariant notNegative = value >= 0
            """;

    private static final String LINES = """
            module shop.lines exposing ( Line, total )
            import shop.money ( Money )

            data Line = { price: Money, quantity: Int }

            behavior total : (line: Line) -> Int
            let total (line) = line.price.value * line.quantity
            """;

    private record Ran(int ended, String printed, String said) {
    }

    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aLibraryIsWrittenWithoutABindingWhereNoneIsAskedFor(@TempDir Path into) throws Exception {
        Path model = sources(into, Map.of("money.sou", MONEY, "lines.sou", LINES));

        Ran ran = run("--library", into.resolve("native").toString(), model.toString());

        assertThat(ran.ended()).as(ran.said()).isZero();
        assertThat(into.resolve("native").resolve("souther.h")).exists();
        assertThat(into.resolve("php")).doesNotExist();
    }

    /**
     * A path is written where the system takes it: a {@code ..} after a link steps out of where the
     * link leads, and the file its text would name with the {@code ..} dropped is left as it was.
     */
    @Test
    @BuildsInTheTest("what the command does as it is run")
    void anObjectIsWrittenWhereTheSystemTakesItsPath(@TempDir Path into) throws Exception {
        Path model = sources(into, Map.of("money.sou", MONEY));
        Path work = Files.createDirectories(into.resolve("work"));
        Path other = Files.createDirectories(into.resolve("other/x"));
        try {
            Files.createSymbolicLink(work.resolve("link"), other);
        } catch (UnsupportedOperationException | IOException e) {
            assumeTrue(false, "symbolic links cannot be made here: " + e);
        }
        Path unnamed = Files.writeString(work.resolve("m.o"), "not named");

        Ran ran = run("-o", work.resolve("link/../m.o").toString(), model.toString());

        assertThat(ran.ended()).as(ran.said()).isZero();
        assertThat(into.resolve("other/m.o")).isNotEmptyFile();
        assertThat(unnamed).hasContent("not named");
    }

    @Test
    @BuildsInTheTest("what the command does as it is run")
    void helpWritesTheUsageAndNothingElse(@TempDir Path into) {
        String out = into.resolve("out").toString();
        // Asked for on its own, or among what would be a command: what it asks is how the command is
        // written, which is answered and is not a refusal, and nothing is built or fetched for it.
        for (String[] args : new String[][] {
            {"--help"},
            {"-h"},
            {"--library", out, "m.sou", "--help"},
            {"--help", "--fetch", "--offline"},
        }) {
            Ran ran = run(args);

            assertThat(ran.ended()).as(String.join(" ", args)).isZero();
            assertThat(ran.printed()).as(String.join(" ", args))
                    .startsWith("usage: souther compile --target native")
                    .contains("--help, -h");
            assertThat(ran.said()).as(String.join(" ", args)).isEmpty();
        }
        assertThat(into.resolve("out")).doesNotExist();
    }

    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aCommandSaysWhatItLacks() {
        refused("nothing at all");
        refused("no source", "--library", "out");
        refused("neither -o nor --library", "m.sou");
        assertThat(run("m.sou").said()).startsWith("-o <object> or --library <dir> says what to"
                + " write; name one\n");
        assertThat(run("--library", "out").said()).startsWith("name the sources to compile\n");
    }

    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aCommandIsOneOutput() {
        refused("options for two outputs", "-o", "a.o", "--library", "out", "m.sou");
        refused("--with without a library", "-o", "a.o", "--with", "b.o", "m.sou");
        refused("--binding php without a library", "-o", "a.o", "--binding", "php", "php",
                "--binding-option", "namespace=N", "m.sou");
        refused("the binding inside the library", "--library", "out", "--binding", "php",
                "out/php", "--binding-option", "namespace=N", "m.sou");
        refused("the library inside the binding", "--library", "php/out", "--binding", "php",
                "php", "--binding-option", "namespace=N", "m.sou");
        refused("the binding as the library on a disk that does not tell case apart",
                "--library", "out/lib", "--binding", "php", "out/LIB",
                "--binding-option", "namespace=N", "m.sou");
        refused("the binding inside the library in another case", "--library", "out",
                "--binding", "php", "OUT/php", "--binding-option", "namespace=N", "m.sou");
        refused("--binding rust without a library", "-o", "a.o", "--binding", "rust", "rust",
                "--binding-option", "crate=c", "m.sou");
        refused("the Rust binding inside the library", "--library", "out", "--binding", "rust",
                "out/rust", "--binding-option", "crate=c", "m.sou");
        refused("the PHP binding inside the Rust one", "--library", "out", "--binding", "rust",
                "b", "--binding-option", "crate=c", "--binding", "php", "b/php",
                "--binding-option", "namespace=N", "m.sou");
        assertThat(run("--library", "out", "--binding", "rust", "out/rust", "m.sou").said())
                .startsWith("--binding rust and --library are each replaced whole");
        refused("one output named twice", "--library", "a", "--library", "b", "m.sou");
        refused("an option wanting a value", "m.sou", "--library");
        refused("no output", "m.sou");
        refused("no source", "--library", "out");
    }

    @Test
    void aCommandIsReadAsTheOutputItNames() throws Exception {
        Main.Command command = ThisProcess.read(new String[]{"-cp", "a" + File.pathSeparator + "b",
                "--library", "out", "--with", "x.o", "--with", "y.o", "--binding", "php", "php",
                "--binding-option", "namespace=N", "m.sou"});

        assertThat(command.classPath()).containsExactly(Path.of("a"), Path.of("b"));
        assertThat(command.output()).isEqualTo(new Main.Output.Library(at("out"),
                List.of(Path.of("x.o"), Path.of("y.o")),
                List.of(binding("php", "php", "namespace", "N"))));
    }

    /**
     * An id of the catalog is read as that binding, and the bindings are asked for in the order the
     * command line names them.
     */
    @Test
    void aCommandAsksForEachBindingItNames() throws Exception {
        Main.Command command = ThisProcess.read(new String[]{"--library", "out", "--binding", "rust",
                "rust", "--binding-option", "crate=acme", "--binding", "go", "go",
                "--binding-option", "package=example.com/shop", "--binding", "php", "php",
                "--binding-option", "namespace=Acme\\Shop", "m.sou"});

        assertThat(command.output()).isEqualTo(new Main.Output.Library(at("out"), List.of(),
                List.of(binding("rust", "rust", "crate", "acme"),
                        binding("go", "go", "package", "example.com/shop"),
                        binding("php", "php", "namespace", "Acme\\Shop"))));
    }

    /** A generator of someone else's takes its place among the catalog's where the line names it. */
    @Test
    void aBindingOfSomeoneElsesKeepsItsPlaceAmongTheCatalogs() throws Exception {
        Main.Command command = ThisProcess.read(new String[]{"--library", "out", "--binding", "go", "go",
                "--binding-option", "package=example.com/shop", "--binding", "build/kotlin.jar",
                "kotlin", "--binding", "php", "php", "--binding-option", "namespace=N", "m.sou"});

        assertThat(command.output()).isEqualTo(new Main.Output.Library(at("out"), List.of(),
                List.of(binding("go", "go", "package", "example.com/shop"),
                        new Main.HostBinding(new Main.Asked.External(new GeneratorRef.Local(
                                Path.of("build/kotlin.jar"))), at("kotlin"), Map.of()),
                        binding("php", "php", "namespace", "N"))));
    }

    /**
     * An option of a binding of the catalog is one its kind takes, and is refused on the command line
     * otherwise; and a binding of the catalog is asked for once.
     */
    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aBindingOfTheCatalogIsRefusedWhatItDoesNotTake() {
        refused("an option the PHP binding does not take", "--library", "out", "--binding", "php",
                "php", "--binding-option", "crate=c", "m.sou");
        assertThat(run("--library", "out", "--binding", "php", "php", "--binding-option",
                "crate=c", "m.sou").said()).startsWith("--binding php takes no option \"crate\";"
                + " it takes namespace\n");
        refused("an option of the PHP binding after a Rust one", "--library", "out", "--binding",
                "php", "php", "--binding", "rust", "rust", "--binding-option", "namespace=N",
                "m.sou");
        refused("a key named twice for a binding of the catalog", "--library", "out", "--binding",
                "php", "php", "--binding-option", "namespace=A", "--binding-option",
                "namespace=B", "m.sou");
        refused("a binding of the catalog named twice", "--library", "out", "--binding", "php",
                "a", "--binding", "php", "b", "m.sou");
        assertThat(run("--library", "out", "--binding", "php", "a", "--binding", "php", "b",
                "m.sou").said()).startsWith("--binding php is named twice\n");
    }

    /**
     * What is written is written beside where it goes and moved there, so where it goes has a
     * directory it stands in and a name of its own. The root of a file system has neither, and is
     * the command written wrong for each thing a command writes, said where the command is read.
     */
    @Test
    @BuildsInTheTest("what the command does as it is run")
    void whatIsWrittenToIsANameInADirectory() {
        String root = Path.of("").toAbsolutePath().getRoot().toString();

        refused("an object written to a root", "-o", root, "m.sou");
        refused("a library written to a root", "--library", root, "m.sou");
        refused("a binding written to a root", "--library", "out", "--binding", "php", root,
                "m.sou");
        assertThat(run("-o", root, "m.sou").said())
                .startsWith("-o names " + root + ", which is no place to write to");
    }

    /** What asks for a binding is {@code --binding} and nothing else, whichever binding it is. */
    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aBindingIsAskedForByNoOptionOfItsOwn() {
        for (String option : List.of("--php", "--rust", "--go", "--namespace", "--crate",
                "--package")) {
            String[] args = {"--library", "out", option, "x", "m.sou"};
            refused(option, args);
            assertThat(run(args).said()).as(option).startsWith("no such option: " + option + "\n");
        }
    }

    /**
     * A generator named with {@code --binding} is read by its coordinate and digest, or as a path; an
     * option of it is split at its first {@code =}, and belongs to the {@code --binding} before it.
     */
    @Test
    void aBindingIsReadWithTheOptionsThatFollowIt() throws Exception {
        String digest = "ab".repeat(32);
        Main.Command command = ThisProcess.read(new String[]{"--library", "out",
                "--binding", "com.acme:souther-binding-kotlin:1.2.0@sha256:" + digest, "kotlin",
                "--binding-option", "package=com.acme.shop", "--binding-option", "style=a=b",
                "--binding", "build/generator.jar", "local",
                "--binding", "/tmp/build@experimental/g:1.jar", "at", "m.sou"});

        assertThat(command.output()).isEqualTo(new Main.Output.Library(at("out"), List.of(),
                List.of(new Main.HostBinding(new Main.Asked.External(new GeneratorRef.Maven(
                                MavenCoordinate.parse("com.acme:souther-binding-kotlin:1.2.0"), digest)),
                                at("kotlin"), Map.of("package", "com.acme.shop", "style", "a=b")),
                        new Main.HostBinding(new Main.Asked.External(new GeneratorRef.Local(
                                Path.of("build/generator.jar"))), at("local"), Map.of()),
                        new Main.HostBinding(new Main.Asked.External(new GeneratorRef.Local(
                                Path.of("/tmp/build@experimental/g:1.jar"))), at("at"),
                                Map.of()))));
    }

    @Test
    @BuildsInTheTest("what the command does as it is run")
    void aBindingIsRefusedWhatItCannotMean() {
        String digest = "ab".repeat(32);
        refused("a coordinate with no digest", "--library", "out", "--binding",
                "com.acme:kotlin:1.2.0", "kotlin", "m.sou");
        refused("a digest that is not SHA-256", "--library", "out", "--binding",
                "com.acme:kotlin:1.2.0@md5:" + digest, "kotlin", "m.sou");
        refused("a digest that is not one", "--library", "out", "--binding",
                "com.acme:kotlin:1.2.0@sha256:abc", "kotlin", "m.sou");
        refused("neither a jar nor a coordinate", "--library", "out", "--binding",
                "build/generator", "kotlin", "m.sou");
        assertThat(run("--library", "out", "--binding", "kotlin", "kotlin", "m.sou").said())
                .startsWith("--binding: \"kotlin\" is none of the generators of this compiler"
                        + " (php, rust, go), a path to a jar, which ends in .jar, or"
                        + " groupId:artifactId:version@sha256:<hex>\n");
        refused("a coordinate of two parts", "--library", "out", "--binding",
                "com.acme:kotlin@sha256:" + digest, "kotlin", "m.sou");
        refused("a --binding with no directory", "--library", "out", "m.sou", "--binding",
                "g.jar");
        refused("an option with no --binding", "--library", "out", "--binding-option", "a=b",
                "m.sou");
        assertThat(run("--library", "out", "--binding-option", "a=b", "m.sou").said())
                .startsWith("--binding-option qualifies the --binding before it, and there is"
                        + " none\n");
        refused("an option after a binding of the catalog", "--library", "out", "--binding",
                "g.jar", "b", "--binding", "php", "php", "--binding-option", "namespace=N",
                "--binding-option", "a=b", "m.sou");
        refused("an option with no key", "--library", "out", "--binding", "g.jar", "b",
                "--binding-option", "=b", "m.sou");
        refused("an option with no =", "--library", "out", "--binding", "g.jar", "b",
                "--binding-option", "ab", "m.sou");
        refused("a key named twice", "--library", "out", "--binding", "g.jar", "b",
                "--binding-option", "a=1", "--binding-option", "a=2", "m.sou");
        refused("a --binding without a library", "-o", "a.o", "--binding", "g.jar", "b", "m.sou");
        refused("a --binding inside the library", "--library", "out", "--binding", "g.jar",
                "out/b", "m.sou");
        refused("two bindings in one directory", "--library", "out", "--binding", "g.jar", "b",
                "--binding", "h.jar", "b", "m.sou");
        refused("--fetch with a --binding", "--fetch", "--binding", "g.jar", "b");
    }

    private static Main.HostBinding binding(String id, String into, String option, String value)
            throws IOException {
        return new Main.HostBinding(new Main.Asked.Standard(KnownBindings.named(id).orElseThrow()),
                at(into), Map.of(option, value));
    }

    /** {@code named} as the command reads it: the path as written, and the place it reaches. */
    private static Main.Destination at(String named) throws IOException {
        return new Main.Destination(Path.of(named), Place.fileReachedBy(Path.of(named)));
    }

    /** Refused, and told why before the usage: a refusal that says only the usage says nothing. */
    private static void refused(String what, String... args) {
        assertThatThrownBy(() -> ThisProcess.read(args)).as(what).isInstanceOf(Main.NotACommand.class);
        Ran ran = run(args);
        assertThat(ran.ended()).as(what).isEqualTo(2);
        assertThat(ran.said()).as(what).doesNotStartWith("usage:").contains("\nusage: ");
    }

    private static Path sources(Path into, Map<String, String> files) throws Exception {
        Path model = into.resolve("model");
        Files.createDirectories(model);
        for (Map.Entry<String, String> each : files.entrySet()) {
            Files.writeString(model.resolve(each.getKey()), each.getValue(), StandardCharsets.UTF_8);
        }
        return model;
    }

    private static Ran run(String... args) {
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        int ended = new Main().run(List.of(args), ThisProcess.writing(
                new PrintStream(printed, true, StandardCharsets.UTF_8),
                new PrintStream(said, true, StandardCharsets.UTF_8)));
        return new Ran(ended, printed.toString(StandardCharsets.UTF_8),
                said.toString(StandardCharsets.UTF_8));
    }
}
