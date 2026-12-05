package souther.bindings.go;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.BindingInput;
import souther.bindings.NotBindable;
import souther.bindings.testkit.TestLibrary;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A directory is asked for at each part of a module's path, and not of the path as a whole: two
 * modules whose paths part ways in case alone at any depth, and a module called where the packages
 * the binding generates for another are written, are refused wherever the binding is generated,
 * with nothing written.
 *
 * <p>Where a module is written is decided by its name, so the modules here declare nothing and no
 * library is built.
 */
class NoTwoModulesAreWrittenInOnePlaceTest {

    @Test
    void twoModulesApartInTheCaseOfAParentAreRefused(@TempDir Path into) {
        refused(into, TestLibrary.ofModules("shop.order", "Shop.customer"),
                "`shop.order`", "`Shop.customer`");
    }

    @Test
    void aModuleWhereWhatIsGeneratedForAnotherIsWrittenIsRefused(@TempDir Path into) {
        refused(into, TestLibrary.ofModules("shop", "shop.Behavior.admit"),
                "`shop.Behavior.admit`", "shop/behavior");
        refused(into, TestLibrary.ofModules("shop.Data.declared", "shop"),
                "`shop.Data.declared`", "shop/data");
    }

    @Test
    void modulesUnderOneParentShareItsDirectory(@TempDir Path into) throws Exception {
        GoBindings.generate(TestLibrary.ofModules("shop.order", "shop.customer", "shop"),
                into.resolve("binding"), "example.com/acme");

        assertThat(into.resolve("binding").resolve("go.mod")).exists();
    }

    private static void refused(Path into, BindingInput modules, String... says) {
        Path binding = into.resolve("binding");

        assertThatThrownBy(() -> GoBindings.generate(modules, binding, "example.com/acme"))
                .isInstanceOf(NotBindable.class).hasMessageContainingAll(says);
        assertThat(binding).as("what a refused binding leaves").doesNotExist();
    }
}
