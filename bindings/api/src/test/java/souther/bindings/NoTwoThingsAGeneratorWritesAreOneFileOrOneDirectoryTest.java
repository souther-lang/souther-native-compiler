package souther.bindings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a generator writes is taken where it goes before any of it is written, and three things are
 * asked at each directory on the way: whether the name is another's there where case is not told
 * apart, whose the directory is, and whether the file is written already.
 */
class NoTwoThingsAGeneratorWritesAreOneFileOrOneDirectoryTest {

    @Test
    void twoSpellingsOfOneNameInOneDirectoryAreRefusedAtWhateverDepth() {
        Output output = new Output();
        output.shared(List.of("shop", "order"), "module `shop.order`");

        assertThatThrownBy(() -> output.shared(List.of("Shop", "customer"), "module `Shop.customer`"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("module `shop.order`")
                .hasMessageContaining("module `Shop.customer`");
        assertThatThrownBy(() -> output.shared(List.of("shop", "ORDER"), "module `shop.ORDER`"))
                .isInstanceOf(NotBindable.class).hasMessageContaining("shop/ORDER");
        assertThatThrownBy(() -> output.file(List.of("shop", "Order"), "x"))
                .isInstanceOf(NotBindable.class).hasMessageContaining("shop/Order");
    }

    @Test
    void aNameComposedAnotherWayIsTheSameName() {
        Output output = new Output();
        output.shared(List.of("é"), "module `é`");

        assertThatThrownBy(() -> output.shared(List.of("é"), "the same letter in two parts"))
                .isInstanceOf(NotBindable.class);
    }

    @Test
    void aSharedDirectoryIsSharedByEveryoneWhoTakesItAsOne() {
        Output output = new Output();
        output.shared(List.of("shop", "order"), "module `shop.order`");
        output.shared(List.of("shop", "customer"), "module `shop.customer`");
        output.shared(List.of("shop"), "module `shop`");
        output.file(List.of("shop", "order", "a"), "a");
        output.file(List.of("shop", "customer", "a"), "a");
    }

    @Test
    void theDirectoryOfOneThingIsNoOthersAndNoSharedOneInEitherOrder() {
        Output first = new Output();
        first.shared(List.of("Shop"), "module `shop`");
        first.owned(List.of("Shop"), "Behavior", "the behaviors of `shop`");
        first.owned(List.of("Shop"), "Behavior", "the behaviors of `shop`");

        assertThatThrownBy(() -> first.shared(List.of("Shop", "Behavior", "Admit"),
                "module `shop.Behavior.Admit`"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("module `shop.Behavior.Admit`")
                .hasMessageContaining("the behaviors of `shop`");
        assertThatThrownBy(() -> first.owned(List.of("Shop"), "Behavior", "something else"))
                .isInstanceOf(NotBindable.class).hasMessageContaining("the behaviors of `shop`");

        Output second = new Output();
        second.shared(List.of("Shop", "Behavior", "Admit"), "module `shop.Behavior.Admit`");
        assertThatThrownBy(() -> second.owned(List.of("Shop"), "Behavior", "the behaviors of `shop`"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("module `shop.Behavior.Admit`")
                .hasMessageContaining("the behaviors of `shop`");
    }

    @Test
    void whatIsUnderOneThingsDirectoryIsItsOwnWithoutBeingTaken() {
        Output output = new Output();
        output.owned(List.of(), "internal", "what defines the binding");
        output.file(List.of("internal", "model", "shop", "a.go"), "a");
        output.file(List.of("internal", "model", "shop", "b.go"), "b");

        assertThatThrownBy(() -> output.shared(List.of("internal", "model"), "module `internal.model`"))
                .isInstanceOf(NotBindable.class);
        assertThatThrownBy(() -> output.file(List.of("internal", "Model", "c.go"), "c"))
                .isInstanceOf(NotBindable.class);
    }

    @Test
    void aFileIsWrittenOnceAndIsNoDirectory() {
        Output output = new Output();
        output.shared(List.of("Shop"), "module `shop`");
        output.file(List.of("Shop", "Order.php"), "the class");
        output.shared(List.of("Shop", "Order"), "module `shop.order`");
        output.file(List.of("Shop", "Order", "Line.php"), "a class under the namespace of that name");

        assertThatThrownBy(() -> output.file(List.of("Shop", "Order.php"), "again"))
                .isInstanceOf(NotBindable.class).hasMessageContaining("Shop/Order.php");
        assertThatThrownBy(() -> output.file(List.of("Shop", "Order"), "a file where a directory is"))
                .isInstanceOf(NotBindable.class);
        assertThatThrownBy(() -> output.shared(List.of("Shop", "Order.php"), "a directory where a file is"))
                .isInstanceOf(NotBindable.class);
    }

    @Test
    void aFileInADirectoryNothingTookIsTheGeneratorsMistake() {
        Output output = new Output();

        assertThatThrownBy(() -> output.file(List.of("shop", "a"), "a"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void nothingIsWrittenUntilAllOfItIs(@TempDir Path into) throws Exception {
        Output output = new Output();
        output.shared(List.of("src", "shop"), "module `shop`");
        output.file(List.of("Cargo.toml"), "the manifest");
        output.file(List.of("src", "shop", "mod.rs"), "the module");
        output.file(List.of("copied"), at -> Files.writeString(at, "what a copy wrote"));
        Path binding = into.resolve("binding");

        assertThat(binding).doesNotExist();
        output.writeTo(binding);

        assertThat(binding.resolve("Cargo.toml")).hasContent("the manifest");
        assertThat(binding.resolve("src").resolve("shop").resolve("mod.rs")).hasContent("the module");
        assertThat(binding.resolve("copied")).hasContent("what a copy wrote");
    }
}
