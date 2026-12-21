package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.compiler.Compiler;
import souther.compiler.command.Environment;
import souther.compiler.jvm.ClassFileImage;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The command as a clone runs it writes a library and the PHP, the Rust and the Go binding of it,
 * from the jars this build made: an application needs no Java of its own to build what it runs.
 *
 * <p>The compiler's own tests hold the command to what it does with any generator's jar, through
 * ones that only record what they were asked. What is here is what needs the real ones: that each
 * jar says it is the generator the catalog names and is compatible with this command, that it is run
 * behind a loader of its own and not from the launcher's class path, and what each refuses before
 * the library is built.
 */
class TheLauncherWritesTheBindingsItFindsTest {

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

    /**
     * Each binding of the catalog is a jar this build made, which says it is that generator, of this
     * major of the API and for this ABI generation, and is loaded as any jar is: nothing of the
     * compiler resolves through its loader.
     */
    @Test
    void everyBindingTheCatalogNamesIsAJarThisBuildMade() throws Exception {
        Environment process = Environment.ofThisProcess();
        Fetching fetching = Fetching.of(process);
        for (KnownBindings.Kind kind : KnownBindings.all()) {
            try (Bindings.Generator generator = Bindings.load(fetching,
                    GeneratorSpec.standard(kind, fetching, process),
                    NativeCompiler.temporary(process))) {
                assertThat(generator.id()).isEqualTo(kind.id());
                assertThat(generator.implementation()).isNotBlank();
                assertThatThrownBy(() -> Class.forName(Main.class.getName(), false,
                        generator.loader())).isInstanceOf(ClassNotFoundException.class);
            }
        }
    }

    /** The command the launcher runs has no generator on its class path, and finds none there. */
    @Test
    void theLaunchersClassPathHoldsNoGenerator() throws Exception {
        String classPath = Files.readString(Path.of("target", "runtime-classpath.txt"));

        assertThat(classPath).isNotBlank().doesNotContain("souther-binding-")
                .doesNotContain("bindings/php").doesNotContain("bindings/rust")
                .doesNotContain("bindings/go");
        assertThat(java.util.ServiceLoader.load(souther.bindings.BindingGenerator.class,
                ClassLoader.getPlatformClassLoader()).stream()).isEmpty();
    }

    @Test
    void aLibraryAndItsBindingAreWrittenFromTheSources(@TempDir Path into) throws Exception {
        Path model = sources(into, Map.of("money.sou", MONEY, "lines.sou", LINES));

        Ran ran = run("--library", into.resolve("native").toString(),
                "--binding", "php", into.resolve("php").toString(),
                "--binding-option", "namespace=Acme\\Shop", model.toString());

        assertThat(ran.ended()).as(ran.said()).isZero();
        assertThat(into.resolve("native").resolve("souther.json")).exists();
        assertThat(into.resolve("php").resolve("Shop").resolve("Lines").resolve("Behavior")
                .resolve("Total.php")).exists();
        assertThat(ran.printed()).contains("from 2 sources").contains("with the PHP generator");
    }

    /**
     * Another build's module is read from its class path, as the souther command reads it, and its
     * object is linked into the library with {@code --with}: both, since the check reads the one
     * and the linker the other.
     */
    @Test
    void aLibraryReachesABuildMadeBefore(@TempDir Path into) throws Exception {
        Path before = sources(into.resolve("before"), Map.of("money.sou", MONEY));
        Path object = into.resolve("money.o");
        assertThat(run("-o", object.toString(), before.toString()).ended()).isZero();
        Path classes = into.resolve("classes");
        for (Map.Entry<String, ClassFileImage> each : Compiler.compile(MONEY).entrySet()) {
            Path file = classes.resolve(each.getKey().replace('.', '/') + ".class");
            Files.createDirectories(file.getParent());
            Files.write(file, each.getValue().bytes());
        }
        Path building = sources(into.resolve("building"), Map.of("lines.sou", LINES));

        Ran ran = run("-cp", classes.toString(), "--library", into.resolve("native").toString(),
                "--with", object.toString(), "--binding", "php", into.resolve("php").toString(),
                "--binding-option", "namespace=Acme", building.toString());

        assertThat(ran.ended()).as(ran.said()).isZero();
        assertThat(into.resolve("php").resolve("Shop").resolve("Money").resolve("Money.php"))
                .as("the other build's type, offered by the object it wrote")
                .exists();
    }

    @Test
    void aNamespacePhpRefusesIsRefusedBeforeTheLibraryIsWritten(@TempDir Path into)
            throws Exception {
        Path model = sources(into, Map.of("money.sou", MONEY));

        Ran ran = run("--library", into.resolve("native").toString(),
                "--binding", "php", into.resolve("php").toString(),
                "--binding-option", "namespace=class", model.toString());

        assertThat(ran.ended()).isEqualTo(2);
        assertThat(ran.said()).contains("class");
        assertThat(into.resolve("native")).doesNotExist();
    }

    /**
     * What a binding is asked with is its generator's to hold it to, and it does so before the
     * library is built, as it does for a name its language will not take.
     */
    @Test
    void aBindingMissingWhatItIsAskedWithIsRefusedBeforeTheLibraryIsWritten(@TempDir Path into)
            throws Exception {
        Path model = sources(into, Map.of("money.sou", MONEY));

        Ran php = run("--library", into.resolve("native").toString(),
                "--binding", "php", into.resolve("php").toString(), model.toString());
        Ran rust = run("--library", into.resolve("native").toString(),
                "--binding", "rust", into.resolve("rust").toString(), model.toString());
        Ran go = run("--library", into.resolve("native").toString(),
                "--binding", "go", into.resolve("go").toString(), model.toString());

        assertThat(php.ended()).isEqualTo(2);
        assertThat(php.said()).contains("the PHP binding wants the option namespace");
        assertThat(rust.ended()).isEqualTo(2);
        assertThat(rust.said()).contains("the Rust binding wants the option crate");
        assertThat(go.ended()).isEqualTo(2);
        assertThat(go.said()).contains("the Go binding wants the option package");
        assertThat(into.resolve("native")).doesNotExist();
    }

    @Test
    void aProgramTheLanguageRefusesWritesNothing(@TempDir Path into) throws Exception {
        Path model = sources(into, Map.of("lines.sou", LINES));

        Ran ran = run("--library", into.resolve("native").toString(),
                "--binding", "php", into.resolve("php").toString(),
                "--binding-option", "namespace=Acme", model.toString());

        assertThat(ran.ended()).isEqualTo(1);
        assertThat(into.resolve("native")).doesNotExist();
        assertThat(into.resolve("php")).doesNotExist();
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
        Environment process = Environment.ofThisProcess();
        int ended = new Main().run(List.of(args), new Environment(process.variables(),
                process.properties(), process.workingDirectory(), process.in(),
                new PrintStream(printed, true, StandardCharsets.UTF_8),
                new PrintStream(said, true, StandardCharsets.UTF_8), false, process.today()));
        return new Ran(ended, printed.toString(StandardCharsets.UTF_8),
                said.toString(StandardCharsets.UTF_8));
    }
}
