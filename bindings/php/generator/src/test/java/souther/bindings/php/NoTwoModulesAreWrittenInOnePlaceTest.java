package souther.bindings.php;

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
 * A namespace is a directory, asked for at each part and not as a whole: a module called where
 * what is generated for another's behaviors or types is written is refused, with nothing written,
 * since a type of it would be the very class the binding generates there. Two modules whose first
 * parts differ in case are one namespace as PHP writes them and share it, and a class and a
 * namespace of one name stand side by side as PHP has them.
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
    void aModuleWhereWhatIsGeneratedForABehaviorIsWrittenIsRefused(@TempDir Path into)
            throws Exception {
        refused(into, SHOP, UNDER_BEHAVIOR, "`shop.Behavior.Admit`", "behaviors of module `shop`");
    }

    @Test
    void aModuleWhereWhatIsGeneratedForATypeIsWrittenIsRefused(@TempDir Path into)
            throws Exception {
        refused(into, SHOP, UNDER_DATA, "`shop.Data.Declared`", "data of module `shop`");
    }

    @Test
    void modulesUnderOneNamespaceShareItAndAClassStandsBesideANamespaceOfItsName(
            @TempDir Path into) throws Exception {
        Generated shared = LibraryBinding.generated(SoutherBindingTest.compile(
                into.resolve("native"), ORDER, CUSTOMER), into.resolve("shared"), "Acme");
        Generated beside = LibraryBinding.generated(SoutherBindingTest.compile(
                into.resolve("native2"), SHOP, ORDER), into.resolve("beside"), "Acme");

        assertThat(shared.root().resolve(Path.of("Shop", "Order", "Order.php"))).exists();
        assertThat(shared.root().resolve(Path.of("Shop", "Customer", "Customer.php"))).exists();
        assertThat(beside.root().resolve(Path.of("Shop", "Order.php"))).exists();
        assertThat(beside.root().resolve(Path.of("Shop", "Order", "Order.php"))).exists();
    }

    private static void refused(Path into, String first, String second, String... says)
            throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), first, second);
        Path binding = into.resolve("binding");

        assertThatThrownBy(() -> LibraryBinding.generated(library, binding, "Acme"))
                .isInstanceOf(NotBindable.class).hasMessageContainingAll(says);
        assertThat(binding).as("what a refused binding leaves").satisfiesAnyOf(
                it -> assertThat(it).doesNotExist(), it -> assertThat(it).isEmptyDirectory());
    }
}
