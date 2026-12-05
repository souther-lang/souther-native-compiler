package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A top module of the model is a module at the root of the crate, beside what the generator
 * declares there. A top module called what the root declares is written after a {@code _}, which
 * begins no name of a model's: a host reaches it at that path, beside the root's own of the name,
 * and the crate is one rustc builds. A module of that name under another is written as it is
 * called.
 */
class ATopModuleNamedAsTheCrateRootIsWrittenAfterAnUnderscoreTest {

    private static final String DECODING = """
            module Decoding exposing ( Quantity, doubled )

            data Quantity = Int
                invariant positive = value > 0

            behavior doubled : (q: Quantity) -> Int
            let doubled (q) = q.value * 2
            """;

    private static final String HOST = """
            use rooted::_Decoding::behavior::doubled;
            use rooted::_Decoding::data::declared::Quantity;
            use rooted::raoh::json::prelude::*;
            use rooted::{Decoding, Library};

            fn main() {
                let path = std::env::args().nth(1).expect("the library's path");
                // SAFETY: the library the binding was generated from.
                let library = unsafe { Library::load(&path) }.expect("the library loads");
                library
                    .run(|run| {
                        let read = Decoding::read(run, |decoding| from_str(&Quantity::decoder(decoding), "4"));
                        let quantity: rooted::_Decoding::Quantity<'_> = read.unwrap().unwrap();
                        println!("doubled: {}", doubled::call(run, quantity).unwrap());
                    })
                    .unwrap();
            }
            """;

    private static final HostSuite.Scenario SCENARIO =
            RustHost.HOSTS.scenario(HOST, "rooted", DECODING);

    @Test
    void aHostReachesATopModuleNamedAsTheDecodingARunLendsBesideIt() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo("""
                doubled: 8
                """);
    }

    @Test
    void aTopModuleIsWrittenAfterAnUnderscoreAndOneUnderAnotherAsItIsCalled(@TempDir Path into)
            throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module Run exposing ( Quantity )

                data Quantity = Int
                """, """
                module raoh exposing ( Line )

                import Run ( Quantity )

                data Line = { quantity: Quantity }
                """, """
                module shop.Run exposing ( Price )

                data Price = Int
                """);

        Generated generated = RustHost.generated(library, into.resolve("binding"), "shop-binding");

        Path sources = generated.root().resolve("src");
        assertThat(Files.readString(sources.resolve("lib.rs")))
                .contains("pub mod _Run;\n", "pub mod _raoh;\n", "pub mod shop;\n")
                .doesNotContain("pub mod Run;", "pub mod raoh;");
        assertThat(sources.resolve("_Run/mod.rs")).exists();
        assertThat(sources.resolve("Run")).doesNotExist();
        assertThat(Files.readString(sources.resolve("_raoh/mod.rs")))
                .contains("crate::_Run::Quantity<'run>", "crate::_raoh::Line<'run>");
        assertThat(Files.readString(sources.resolve("shop/mod.rs"))).contains("pub mod Run;\n");
        assertThat(Files.readString(sources.resolve("shop/Run/mod.rs")))
                .contains("crate::shop::Run::Price<'run>");
    }
}
