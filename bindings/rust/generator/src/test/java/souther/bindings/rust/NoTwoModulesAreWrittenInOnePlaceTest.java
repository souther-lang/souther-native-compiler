package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.BindingInput;
import souther.bindings.NotBindable;
import souther.bindings.testkit.TestLibrary;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A module is a directory, asked for at each part of its path and not of the path as a whole: two
 * modules whose paths part ways in case alone at any depth are refused wherever the crate is
 * generated, with nothing written. What is generated for a module is written inside the module's
 * own file and in no directory, so a module called as one of those places but for case is another
 * module and is written.
 *
 * <p>Where a module is written is decided by its name, so the modules here declare nothing and no
 * library is built.
 */
class NoTwoModulesAreWrittenInOnePlaceTest {

    @Test
    void twoModulesApartInTheCaseOfAParentAreRefused(@TempDir Path into) {
        refused(into, TestLibrary.ofModules("shop.order", "Shop.customer"),
                "`shop::order`", "`Shop::customer`", "src/shop", "src/Shop");
    }

    @Test
    void aModuleCalledAsAPlaceOfTheBindingsButForCaseIsWrittenBesideIt(@TempDir Path into)
            throws Exception {
        Path crate = RustBindings.generate(TestLibrary.ofModules("shop", "shop.order",
                "shop.Behavior.Admit", "shop.Data.Declared"), into.resolve("binding"), "acme");

        assertThat(crate.resolve(Path.of("src", "shop", "mod.rs"))).content()
                .contains("pub mod order;", "pub mod Behavior;", "pub mod Data;");
        assertThat(crate.resolve(Path.of("src", "shop", "Behavior", "Admit", "mod.rs"))).exists();
        assertThat(crate.resolve(Path.of("src", "shop", "Data", "Declared", "mod.rs"))).exists();
    }

    private static void refused(Path into, BindingInput modules, String... says) {
        Path binding = into.resolve("binding");

        assertThatThrownBy(() -> RustBindings.generate(modules, binding, "acme"))
                .isInstanceOf(NotBindable.class).hasMessageContainingAll(says);
        assertThat(binding).as("what a refused binding leaves").doesNotExist();
    }
}
