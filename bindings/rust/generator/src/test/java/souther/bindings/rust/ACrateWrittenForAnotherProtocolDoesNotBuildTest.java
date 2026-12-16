package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A crate the binding writes states the protocol of the runtime crate it was written for, and does
 * not build against a runtime of another, whatever version of it Cargo takes. Every other test
 * builds a crate against the runtime it was written for; this one moves the number the crate
 * states, as a crate written for another protocol would state it, and holds Cargo to refusing the
 * crate for that reason and no other.
 */
class ACrateWrittenForAnotherProtocolDoesNotBuildTest {

    @Test
    void aCrateWrittenForAnotherProtocolIsRefusedWhereItIsBuilt(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module Pricing exposing ( Quantity )

                data Quantity = Int
                """);
        Generated binding = RustHost.generated(library, into.resolve("binding"), "pricing");
        Path loading = binding.root().resolve("src").resolve("__library.rs");
        int protocol = RuntimeCrate.the().protocol();
        String stated = "souther_binding_runtime::PROTOCOL == " + protocol + ",";
        String written = Files.readString(loading, StandardCharsets.UTF_8);
        assertThat(written).contains(stated);
        Files.writeString(loading, written.replace(stated,
                "souther_binding_runtime::PROTOCOL == " + (protocol + 1) + ","), StandardCharsets.UTF_8);

        assertThat(RustHost.refused(into, binding, "pricing", "use pricing as _;\n\nfn main() {}\n"))
                .contains("this binding was written for another protocol of souther-binding-runtime");
    }
}
