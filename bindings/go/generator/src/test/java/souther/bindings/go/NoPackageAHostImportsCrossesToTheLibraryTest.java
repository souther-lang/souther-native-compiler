package souther.bindings.go;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a module is, its types and everything that calls the library or is called by it, is in
 * packages no host can import. A package a host imports names those types and calls those
 * functions: it uses no cgo, shows no type of the C declarations, and defines no type of its own,
 * so a value has one type however many packages offer it. What is defined depends on none of the
 * packages that offer it.
 */
class NoPackageAHostImportsCrossesToTheLibraryTest {

    private static final String SHOP = """
            module shop exposing ( Line, Owed, Settled, quote, charge, lineOf )

            data Line = { sku: String, amount: Int }
            data Owed = Int
            data Settled

            behavior discountFor : (sku: String) -> Int

            behavior quote : (sku: String, count: Int) -> Int
                depends on discountFor
            let quote (sku, count, discountFor) = count - discountFor(sku)

            behavior charge : (paid: Int) -> Owed | Settled
            let charge (paid) = if paid > 0 then Settled else Owed(paid)

            behavior lineOf : (sku: String) -> Line
            let lineOf (sku) = Line { sku = sku, amount = 1 }
            """;

    private static final String IMPORT_PATH = "example.com/shop";

    private static final Pattern IMPORTED = Pattern.compile("\"(" + Pattern.quote(IMPORT_PATH)
            + "(?:/[^\"]*)?)\"");

    private static final Pattern TYPE = Pattern.compile("(?m)^type (\\w+)(?:\\[[^\\]]*\\])?(.*)$");

    @Test
    void whatAHostImportsOnlyNamesWhatIsDefinedOutOfItsReach(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), SHOP);

        Generated binding = GoHost.generated(library, into.resolve("binding"), IMPORT_PATH);

        List<Path> offered = new ArrayList<>();
        List<Path> defined = new ArrayList<>();
        for (Path file : binding.files()) {
            Path place = binding.root().relativize(file);
            (place.startsWith("internal") ? defined : offered).add(file);
        }
        // The callback of the behavior a host implements is among what is defined, so the test
        // is asking about a binding that has a boundary to keep out of sight.
        assertThat(defined).anySatisfy(file -> assertThat(read(file)).contains("//export "));
        assertThat(offered).anySatisfy(file -> assertThat(read(file))
                .contains("func Implement("));
        assertThat(offered).anySatisfy(file -> assertThat(read(file)).contains("type Line = "));

        for (Path file : offered) {
            String name = file.getFileName().toString();
            assertThat(name).as("what is beside a package a host imports")
                    .matches(".*\\.go|go\\.mod");
            String written = read(file);
            assertThat(written).as("%s", file).doesNotContain("import \"C\"", "C.", "unsafe");
            Matcher types = TYPE.matcher(written);
            while (types.find()) {
                assertThat(types.group(2)).as("type %s of %s", types.group(1), file)
                        .startsWith(" = ");
            }
        }
        for (Path file : defined) {
            Matcher imports = IMPORTED.matcher(read(file));
            while (imports.find()) {
                assertThat(imports.group(1)).as("what %s imports", file)
                        .startsWith(IMPORT_PATH + "/internal/");
            }
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
