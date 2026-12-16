package souther.bindings.php;

import souther.bindings.testkit.SoutherBindingTest;
import souther.nativecode.Generated;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.Manifest;
import souther.nativecode.ManifestReader;
import souther.bindings.Manifest.Case;
import souther.bindings.Manifest.Function;
import souther.bindings.Manifest.Parameter;
import souther.bindings.Manifest.Type;
import souther.bindings.Manifest.Word;
import souther.bindings.Owning;
import souther.nativecode.Documents;


import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every record the PHP generator holds a collection in owns it, as the shared package's records do
 * ({@code WhatARecordHoldsIsItsOwnTest}), and every such record the package declares is asked of.
 * What a generation answers is asked of as a caller holds it; what only the generator makes is made
 * here as it makes it.
 */
class WhatAPhpRecordHoldsIsItsOwnTest {

    @Test
    void everyCollectionAPhpRecordHoldsIsItsOwn(@TempDir Path into) throws Exception {
        Generated generated = LibraryBinding.generated(SoutherBindingTest.compile(into.resolve("native"), """
                        module m exposing ( Kept )

                        data Kept = Int
                        """), into.resolve("php"), "Acme");
        Type.Union either = new Type.Union(List.of(
                new Case.Declared("m", "Found"), new Case.Declared("m", "Missing")));
        Crossing.Member found = new Crossing.Member(Crossing.Whole.product("\\Acme\\M\\Found"),
                null);
        Crossing.Member missing = new Crossing.Member(
                Crossing.Whole.product("\\Acme\\M\\Missing"), null);
        Crossing.Whole count = java.util.Objects.requireNonNull(Crossing.Whole.primitive(souther.bindings.Manifest.Primitive.INT, Word.INT));
        Function which = new Function("which", List.of(Parameter.given(Word.VALUE)), Word.CASE);

        Owning owning = new Owning();
        owning.walk(generated);
        owning.walk(new Crossing.OneOf(either, List.of(found, missing)));
        owning.walk(new Crossing.Told(which, "\\Acme\\M\\Found|\\Acme\\M\\Missing",
                List.of(found, missing), "`m.find`"));
        owning.walk(Crossing.admit(count, "$n", "admitted", "$session", "not an int"));
        owning.walk(new Crossing.GivenTuple(List.of(count, count)));
        owning.walk(new Crossing.ReceivedTuple(List.of(count, count)));
        Manifest.FunctionCrossing crossing = ManifestReader.read(Documents.surface(Documents.FUNCTIONS,
                into.resolve("functions")).manifest()).modules().getFirst().functions().getFirst();
        owning.walk(new Crossing.GivenFunction(List.of(count), count, crossing, "\\Acme\\Binding",
                java.util.Objects.requireNonNull(crossing.make()).implement() + "#0"));
        owning.walk(new Crossing.ReceivedFunction(List.of(count), count, crossing,
                "\\Acme\\Binding"));

        assertThat(owning.wrong).isEmpty();
        assertThat(Owning.collectionsIn(PhpBindings.class, "souther.bindings.php")).contains(
                Crossing.OneOf.class.getName() + ".members");
        assertThat(owning.asked).containsAll(Owning.collectionsIn(PhpBindings.class, "souther.bindings.php"));
    }
}
