package souther.bindings.php;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.BindingInput;
import souther.bindings.NotBindable;
import souther.bindings.testkit.TestLibrary;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A namespace is a directory, asked for at each part and not as a whole: a module called where
 * what is generated for another's behaviors or types is written is refused, with nothing written,
 * since a type of it would be the very class the binding generates there. Two modules whose first
 * parts differ in case are one namespace as PHP writes them, and share it.
 *
 * <p>Where a module is written is decided by its name, so the modules here declare nothing and no
 * library is built.
 */
class NoTwoModulesAreWrittenInOnePlaceTest {

    @Test
    void aModuleWhereWhatIsGeneratedForAnotherIsWrittenIsRefused(@TempDir Path into) {
        refused(into, TestLibrary.ofModules("shop", "shop.Behavior.Admit"),
                "`shop.Behavior.Admit`", "behaviors of module `shop`");
        refused(into, TestLibrary.ofModules("shop.Data.Declared", "shop"),
                "`shop.Data.Declared`", "data of module `shop`");
    }

    /**
     * A module Windows reads as a device has no directory there, and so no namespace PSR-4 maps:
     * refused, as a type so called is, wherever the binding is generated.
     */
    @Test
    void aModuleCalledAsAWindowsDeviceIsRefused(@TempDir Path into) {
        refused(into, TestLibrary.ofModules("shop.aux"), "`shop.aux`", "Shop/Aux", "device");
    }

    /** Two modules PHP would write as one namespace, and every class of the two as one another's. */
    @Test
    void twoModulesThatAreOneNamespaceAreRefused(@TempDir Path into) {
        refused(into, TestLibrary.ofModules("shop.order", "Shop.order"),
                "`shop.order`", "`Shop.order`");
    }

    @Test
    void modulesWhoseNamespacesAreOneShareIt(@TempDir Path into) throws Exception {
        PhpBindings.generate(TestLibrary.ofModules("shop.order", "Shop.customer", "shop"),
                into.resolve("binding"), "Acme");

        assertThat(into.resolve("binding").resolve("autoload.php")).exists();
    }

    private static void refused(Path into, BindingInput modules, String... says) {
        Path binding = into.resolve("binding");

        assertThatThrownBy(() -> PhpBindings.generate(modules, binding, "Acme"))
                .isInstanceOf(NotBindable.class).hasMessageContainingAll(says);
        assertThat(binding).as("what a refused binding leaves").doesNotExist();
    }
}
