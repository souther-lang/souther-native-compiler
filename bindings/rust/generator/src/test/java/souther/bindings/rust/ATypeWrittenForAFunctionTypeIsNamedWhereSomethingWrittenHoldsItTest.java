package souther.bindings.rust;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.BindingInput;
import souther.bindings.Manifest;
import souther.bindings.Manifest.Declaration;
import souther.bindings.Manifest.Reach;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Documents;
import souther.nativecode.Generated;
import souther.nativecode.ManifestReader;
import souther.nativecode.NativeCompiler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The types written for a function type are named by the generator, from what the function takes
 * and answers, among the shapes of the module that says the type ({@code data::shape}), where no
 * type of the model's is: a type of the model's called what one of them is called is written
 * beside it. They are written where something the binding writes holds a function of the type, so
 * a type nothing a host reaches holds has none.
 *
 * <p>No source publishes a function value, so the manifest is the one of the document the hosts of
 * function values are held to ({@link Documents#FUNCTIONS}), restated.
 */
class ATypeWrittenForAFunctionTypeIsNamedWhereSomethingWrittenHoldsItTest {

    /** Module {@code m}: values of {@code (Int) -> Int} and of types that take and answer one. */
    private static BindingInput functions;

    @BeforeAll
    static void built(@TempDir Path into) throws Exception {
        NativeCompiler.Library library = Documents.library(Documents.FUNCTIONS, into);
        functions = ManifestReader.input(library.manifest(), library.declarations());
    }

    @Test
    void aTypeCalledWhatAFunctionTypeIsCalledIsWrittenBesideIt(@TempDir Path into) throws Exception {
        BindingInput input = with(with(functions, "m", declaring("Fn1_Int_Int")), "m",
                declaring("Fn1_Int_Int_Host"));

        String written = Files.readString(RustHost.generated(input, into, "m-binding").root()
                .resolve("src/m/mod.rs"));

        assertThat(written)
                .contains("pub use self::data::declared::Fn1_Int_Int::Type as Fn1_Int_Int;",
                        "pub use self::data::declared::Fn1_Int_Int_Host::Type as Fn1_Int_Int_Host;",
                        "        pub mod Fn1_Int_Int {", "        pub mod Fn1_Int_Int_Host {")
                .containsOnlyOnce("        pub struct Fn1_Int_Int<'run>(")
                .containsOnlyOnce("        pub type Fn1_Int_Int_Host = ")
                .contains("-> std::result::Result<crate::m::data::shape::Fn1_Int_Int<'run>, ");
        String declared = written.substring(written.indexOf("    pub mod declared {"),
                written.indexOf("    pub mod shape {"));
        assertThat(declared).doesNotContain("pub struct Fn1_Int_Int<'run>(");
    }

    @Test
    void aFunctionTypeNoValueAHostReadsHoldsIsNotWritten(@TempDir Path into) throws Exception {
        BindingInput input = with(functions, "m", unread());

        assertThat(written(RustHost.generated(input, into, "m-binding")))
                .doesNotContain("Fn1_Int_Int", "pub mod shape");
    }

    @Test
    void aFunctionTypeAnotherTakesOrAnswersIsWrittenOnce(@TempDir Path into) throws Exception {
        String written = written(RustHost.generated(functions, into, "m-binding"));

        assertThat(written).containsOnlyOnce("pub struct Fn1_Int_Int<'run>(")
                .containsOnlyOnce("pub struct Fn2_Fn1_Int_Int_Int_Int<'run>(")
                .containsOnlyOnce("pub struct Fn1_Int_Fn1_Int_Int<'run>(");
    }

    /**
     * A function type belongs to the module that says it: a second module saying the same type has
     * its own among its own shapes, and is written it whether or not the first is.
     */
    @Test
    void twoModulesThatSayOneFunctionTypeEachHaveTheirOwn(@TempDir Path into) throws Exception {
        BindingInput two = TestLibrary.restated(functions, modules -> List.of(modules.getFirst(),
                called("n", modules.getFirst())));

        Generated generated = RustHost.generated(two, into.resolve("two"), "m-binding");
        assertThat(Files.readString(generated.root().resolve("src/m/mod.rs")))
                .containsOnlyOnce("pub struct Fn1_Int_Int<'run>(");
        assertThat(Files.readString(generated.root().resolve("src/n/mod.rs")))
                .containsOnlyOnce("pub struct Fn1_Int_Int<'run>(")
                .contains("crate::n::data::shape::Fn1_Int_Int<'x>")
                .doesNotContain("crate::m::data::shape::Fn1_Int_Int");

        Generated unreadInOne = RustHost.generated(with(two, "m", unread()), into.resolve("unread"),
                "m-binding");
        assertThat(Files.readString(unreadInOne.root().resolve("src/m/mod.rs")))
                .doesNotContain("Fn1_Int_Int");
        assertThat(Files.readString(unreadInOne.root().resolve("src/n/mod.rs")))
                .containsOnlyOnce("pub struct Fn1_Int_Int<'run>(");
    }

    private static BindingInput with(BindingInput input, String module,
                                     UnaryOperator<Manifest.Module> restating) {
        return TestLibrary.restated(input, modules -> modules.stream()
                .map(it -> it.name().equals(module) ? restating.apply(it) : it).toList());
    }

    /** A module with a type called {@code name} beside what it has, which no host builds or reads. */
    private static UnaryOperator<Manifest.Module> declaring(String name) {
        return it -> {
            List<Declaration> declarations = new ArrayList<>(it.declarations());
            declarations.add(new Declaration.Unit(name, new Reach.Unavailable<>(), null, null, null));
            return new Manifest.Module(it.name(), it.behaviors(), it.constructions(),
                    it.injections(), it.values(), declarations, it.lists(), it.functions());
        };
    }

    /** A module whose values no host reads. */
    private static UnaryOperator<Manifest.Module> unread() {
        return it -> new Manifest.Module(it.name(), it.behaviors(), it.constructions(),
                it.injections(), it.values().stream().map(each -> new Manifest.PublishedValue(
                        each.name(), each.type(), new Reach.Unavailable<>())).toList(),
                it.declarations(), it.lists(), it.functions());
    }

    private static Manifest.Module called(String name, Manifest.Module it) {
        return new Manifest.Module(name, it.behaviors(), it.constructions(), it.injections(),
                it.values(), it.declarations(), it.lists(), it.functions());
    }

    private static String written(Generated generated) throws IOException {
        StringBuilder written = new StringBuilder();
        for (Path file : generated.files()) {
            written.append(Files.readString(file));
        }
        return written.toString();
    }
}
