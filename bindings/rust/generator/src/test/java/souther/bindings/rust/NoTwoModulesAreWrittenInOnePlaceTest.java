package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.NotBindable;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A module is a directory, asked for at each part of its path and not of the path as a whole: two
 * modules whose paths part ways in case alone at any depth are refused wherever the crate is
 * generated, with nothing written. What is generated for a module is written inside the module's
 * own file and in no directory, so a module called as one of those places but for case is another
 * module and is written.
 */
class NoTwoModulesAreWrittenInOnePlaceTest {

    private static final String ORDER = """
            module shop.order exposing ( Order )

            data Order = Int
            """;

    /** A module whose first part is another's in another case. */
    private static final String CUSTOMER = """
            module Shop.customer exposing ( Customer )

            data Customer = Int
            """;

    private static final String SHOP = """
            module shop exposing ( Order, admit )

            data Order = Int

            behavior rate : (n: Int) -> Int

            behavior admit : (n: Int) -> Int
                depends on rate
            let admit (n, rate) = rate(n)
            """;

    /** A module called where what is generated for a behavior of `shop` is written, but for case. */
    private static final String UNDER_BEHAVIOR = """
            module shop.Behavior.Admit exposing ( Bound )

            data Bound = Int
            """;

    /** A module called where what is generated for the types of `shop` is written, but for case. */
    private static final String UNDER_DATA = """
            module shop.Data.Declared exposing ( Order )

            data Order = Int
            """;

    @Test
    void twoModulesApartInTheCaseOfAParentAreRefused(@TempDir Path into) throws Exception {
        refused(into, ORDER, CUSTOMER, "`shop::order`", "`Shop::customer`", "src/shop", "src/Shop");
    }

    @Test
    void aModuleCalledAsAPlaceOfTheBindingsButForCaseIsWritten(@TempDir Path into)
            throws Exception {
        Generated behavior = RustHost.generated(SoutherBindingTest.compile(
                into.resolve("native"), SHOP, UNDER_BEHAVIOR), into.resolve("behavior"), "acme");
        Generated data = RustHost.generated(SoutherBindingTest.compile(
                into.resolve("native2"), SHOP, UNDER_DATA), into.resolve("data"), "acme");

        assertThat(behavior.root().resolve(Path.of("src", "shop", "Behavior", "Admit", "mod.rs")))
                .exists();
        assertThat(behavior.root().resolve(Path.of("src", "shop", "mod.rs"))).content()
                .contains("pub mod Behavior;", "pub mod behavior {");
        assertThat(data.root().resolve(Path.of("src", "shop", "Data", "Declared", "mod.rs")))
                .exists();
    }

    private static void refused(Path into, String first, String second, String... says)
            throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), first, second);
        Path binding = into.resolve("binding");

        assertThatThrownBy(() -> RustHost.generated(library, binding, "acme"))
                .isInstanceOf(NotBindable.class).hasMessageContainingAll(says);
        assertThat(binding).as("what a refused binding leaves").satisfiesAnyOf(
                it -> assertThat(it).doesNotExist(), it -> assertThat(it).isEmptyDirectory());
    }
}
