package souther.bindings.php;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.BindingInput;
import souther.bindings.Manifest;
import souther.bindings.Manifest.Declaration;
import souther.bindings.Manifest.Reach;
import souther.bindings.NotBindable;
import souther.bindings.testkit.TestLibrary;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * PSR-4 puts a class in the file its name is, and Windows keeps no file of a device's name
 * ({@code CON}, {@code NUL}, {@code COM1}, ...). A type or a module of the model's, which a host
 * names as the model does, so called is refused, with nothing written, wherever the binding is
 * generated. The class of a behavior is the generator's to name, and goes after {@code _}, as a
 * word PHP reserves does; a name beside a device's ({@code console}, {@code com10}) is written as
 * it is. That a host loads and calls such a class, and binds what requires one, is held where the
 * names a binding writes are run ({@link WhatTheBindingGeneratesTakesNoNameOfTheModelsTest}).
 *
 * <p>Where a type or a module is written is decided by its name, so no library is built here.
 */
class ANameWindowsKeepsNoFileOfIsRefusedOrWrittenApartTest {

    @Test
    void aTypeOrAModuleCalledAsADeviceIsRefusedWithNothingWritten(@TempDir Path into) {
        BindingInput type = TestLibrary.restated(TestLibrary.ofModules("m"), modules -> List.of(
                new Manifest.Module("m", List.of(), List.of(), List.of(), List.of(),
                        List.of(new Declaration.Unit("Con", new Reach.Unavailable<>(), null, null,
                                null)), List.of(), List.of())));

        refused(into.resolve("type"), type, "M/Con.php", "Windows");
        refused(into.resolve("module"), TestLibrary.ofModules("shop.aux"), "`shop.aux`", "Shop/Aux",
                "Windows");
    }

    @Test
    void theClassOfABehaviorCalledAsADeviceIsWrittenAfterAnUnderscoreAndNoOtherIs() {
        assertThat(PhpNames.place("nul")).isEqualTo("_Nul");
        assertThat(PhpNames.place("com1")).isEqualTo("_Com1");
        assertThat(PhpNames.place("console")).isEqualTo("Console");
        assertThat(PhpNames.place("com10")).isEqualTo("Com10");
    }

    private static void refused(Path binding, BindingInput input, String... says) {
        assertThatThrownBy(() -> PhpBindings.generate(input, binding, "Acme"))
                .isInstanceOf(NotBindable.class).hasMessageContainingAll(says);
        assertThat(binding).as("what a refused binding leaves").doesNotExist();
    }
}
