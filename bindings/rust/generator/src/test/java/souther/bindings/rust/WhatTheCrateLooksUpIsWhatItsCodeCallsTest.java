package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.BindingInput;
import souther.bindings.Manifest;
import souther.bindings.Manifest.Declaration;
import souther.bindings.Manifest.Reach;
import souther.bindings.testkit.TestLibrary;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the crate looks up in the library is what its code calls through: a function of the
 * library's or one of the runtime's. Code reads them through fields of the library that begin with
 * {@code __}, which begins no name of a model's, so a type the model declares in a module called
 * {@code symbols} or {@code library.words}, which the crate's comments name, is no call.
 *
 * <p>What is looked up is decided by what is written, so no library is built.
 */
class WhatTheCrateLooksUpIsWhatItsCodeCallsTest {

    @Test
    void aTypeInAModuleCalledAsTheLibrarysFieldsWereIsNoCall(@TempDir Path into) throws Exception {
        BindingInput input = TestLibrary.restated(TestLibrary.ofModules("symbols", "library.words"),
                modules -> modules.stream().map(it -> new Manifest.Module(it.name(), it.behaviors(),
                        it.constructions(), it.injections(), it.values(),
                        List.<Declaration>of(new Declaration.Unit("Order",
                                new Reach.Unavailable<>(), null, null, null)),
                        it.lists(), it.functions())).toList());

        Path sources = RustHost.generated(input, into.resolve("binding"), "acme").root()
                .resolve("src");

        assertThat(Files.readString(sources.resolve("lib.rs")))
                .contains("`symbols.Order`", "`library.words.Order`");
        assertThat(Files.readString(sources.resolve("__ffi.rs"))).contains("Ok(Symbols {})");
        assertThat(Files.readString(sources.resolve("__library.rs"))).doesNotContain("__words");
    }
}
