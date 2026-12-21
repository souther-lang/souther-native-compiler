package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A module of the model's is a module Rust reads where its parent is written, and no file or
 * directory. So what a file system or Cargo makes of a file's name is asked of no name of a
 * model's: modules apart in case alone are two modules, and one called {@code lib}, {@code mod},
 * {@code bin} or {@code main} is a module like any other.
 *
 * <p>Where a module is written is decided by its name, so the modules here declare nothing and no
 * library is built.
 */
class NoModuleOfTheModelsIsAFileTest {

    @Test
    void whateverAModuleIsCalledTheCrateHasTheSameFiles(@TempDir Path into) throws Exception {
        Generated generated = RustHost.generated(TestLibrary.ofModules("shop.order",
                "Shop.customer", "lib", "shop.mod", "bin", "main", "shop.Behavior.Admit"),
                into.resolve("binding"), "acme");

        try (Stream<Path> files = Files.walk(generated.root().resolve("src"))) {
            assertThat(files.filter(Files::isRegularFile)
                    .map(it -> it.getFileName().toString()))
                    .containsExactlyInAnyOrder("lib.rs", "__ffi.rs", "__library.rs");
        }
        assertThat(RustHost.modules(generated)).containsOnlyKeys(List.of(), List.of("shop"),
                List.of("shop", "order"), List.of("Shop"), List.of("Shop", "customer"),
                List.of("lib"), List.of("shop", "r#mod"), List.of("bin"), List.of("main"),
                List.of("shop", "Behavior"), List.of("shop", "Behavior", "Admit"));
    }
}
