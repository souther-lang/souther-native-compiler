package souther.bindings.go;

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
 * and answers, for the module that says the type, and a host is offered them in a package of their
 * own: a type of the model's called what one of them is called is written beside it. They are
 * written where something the binding writes holds a function of the type, so a type nothing a
 * host reaches holds has none.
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
        BindingInput input = with(with(with(functions, "m", declaring("Fn1_Int_Int")), "m",
                declaring("Fn1_Int_Int_Host")), "m", declaring("F_Fn1_Int_Int"));

        Generated generated = GoHost.generated(input, into, "example.com/m");

        assertThat(Files.readString(generated.root().resolve("m/souther.go")))
                .contains("type Fn1_Int_Int = ", "type Fn1_Int_Int_Host = ", "type F_Fn1_Int_Int = ");
        assertThat(Files.readString(generated.root().resolve("m/data/shape/souther.go")))
                .contains("type Fn1_Int_Int = ", "type Fn1_Int_Int_Host = ", "func Fn1_Int_Int_Of(");
        assertThat(inPackage(generated, "m")).containsOnlyOnce("type F_Fn1_Int_Int struct {");
    }

    @Test
    void aFunctionTypeNoValueAHostReadsHoldsTakesNoName(@TempDir Path into) throws Exception {
        BindingInput input = with(with(functions, "m", declaring("FnIntToInt")), "m", unread());

        assertThat(written(GoHost.generated(input, into, "example.com/m")))
                .doesNotContain("F_Fn1_Int_Int", "FnIntToIntHost");
    }

    @Test
    void aFunctionTypeAnotherTakesOrAnswersIsWrittenOnce(@TempDir Path into) throws Exception {
        String written = written(GoHost.generated(functions, into, "example.com/m"));

        assertThat(written).containsOnlyOnce("type F_Fn1_Int_Int struct {")
                .containsOnlyOnce("type F_Fn2_Fn1_Int_Int_Int_Int struct {")
                .containsOnlyOnce("type F_Fn1_Int_Fn1_Int_Int struct {");
    }

    /**
     * A function type belongs to the module that says it: a second module saying the same type has
     * its own, held to its own package's names, and a type of that name in one package says
     * nothing of the other.
     */
    @Test
    void twoModulesThatSayOneFunctionTypeEachHaveTheirOwn(@TempDir Path into) throws Exception {
        BindingInput two = TestLibrary.restated(functions, modules -> List.of(modules.getFirst(),
                called("n", modules.getFirst())));

        Generated generated = GoHost.generated(two, into.resolve("two"), "example.com/m");
        assertThat(inPackage(generated, "m")).containsOnlyOnce("type F_Fn1_Int_Int struct {");
        assertThat(inPackage(generated, "n")).containsOnlyOnce("type F_Fn1_Int_Int struct {");

        BindingInput takenInOne = with(with(two, "m", declaring("FnIntToInt")), "m", unread());
        assertThat(inPackage(GoHost.generated(takenInOne, into.resolve("taken"), "example.com/m"),
                "n")).containsOnlyOnce("type F_Fn1_Int_Int struct {");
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

    /** What is written in the directory of the package {@code name}, and in no other. */
    private static String inPackage(Generated generated, String name) throws IOException {
        StringBuilder written = new StringBuilder();
        for (Path file : generated.files()) {
            if (file.getParent().equals(generated.root().resolve("internal/model").resolve(name))) {
                written.append(Files.readString(file));
            }
        }
        assertThat(written).as("the package %s", name).isNotEmpty();
        return written.toString();
    }
}
