package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.compiler.Compiler;
import souther.compiler.meta.ModulePath;
import souther.compiler.program.CheckedProgram;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * An object linked with another build's is held to what it was built against of that build
 * (issue #172).
 *
 * <p>A program reads another build's modules off the path and is linked with that build's object.
 * The object may be of another form of those modules than the path was: rebuilt alone after a
 * change. Both are of one ABI generation, and the symbols resolve or not by nothing a change to a
 * declaration says, so a link of the two runs against declarations it was not compiled for. Each
 * object records what it offers and what it was built against, declaration by declaration, and the
 * link is refused where the two disagree.
 *
 * <p>Refused exactly where code generated against one form is wrong against the other, and linked
 * where it is not: a body, a clause's condition or a parameter's name changed is the other build
 * running other code under the same linkage, and refusing it would ask every build reaching a
 * module to be rebuilt whenever the module is.
 */
class AnObjectIsHeldToWhatItWasBuiltAgainstTest {

    private static final String LOOKUP = """
            module lib.lookup exposing ( lookup )

            behavior lookup : (n: Int) -> Int
            """;

    private static final String CALCULATING = """
            module app.service exposing ( calculate )
            import lib.lookup ( lookup )

            behavior calculate : (n: Int) -> Int
                depends on lookup
            let calculate (n, lookup) = lookup(n)
            """;

    /**
     * The case the issue names: an `ensures` added and the module rebuilt alone. The caller holds
     * an answer a host gives to it, so the caller built before holds nothing.
     */
    @Test
    void aCallerBuiltBeforeAnEnsuresWasAddedIsRefused(@TempDir Path into) {
        String checked = """
                module lib.lookup exposing ( lookup )

                behavior lookup : (n: Int) -> Int
                    ensures notAbove = value <= n
                """;

        assertThatThrownBy(() -> linked(LOOKUP, checked, CALCULATING, into))
                .hasMessageContaining("was built against another form of the behavior"
                        + " lib.lookup.lookup than")
                .hasMessageContaining("answer held by: built against nothing, offered who calls");
    }

    @Test
    void aCallerLinkedWithTheBuildItWasBuiltAgainstLinks(@TempDir Path into) throws Exception {
        NativeCompiler.Library library = linked(LOOKUP, LOOKUP, CALCULATING, into);

        assertThat(library.library()).exists();
    }

    /**
     * What the other build's code does is that build's: a body, a clause's condition and a
     * parameter's name are not what a call into it is generated from.
     */
    @Test
    void aBodyAClausesConditionOrAParametersNameChangedLinks(@TempDir Path into)
            throws Exception {
        String before = """
                module lib.rates exposing ( Rate, twice )

                data Rate = Int
                    invariant notNegative = value >= 0

                behavior twice : (a: Int) -> Int
                    ensures doubled = value >= a
                let twice (a) = a * 2
                """;
        String after = """
                module lib.rates exposing ( Rate, twice )

                data Rate = Int
                    invariant notNegative = value >= 1

                behavior twice : (b: Int) -> Int
                    ensures doubled = value >= b + 0
                let twice (b) = b + b
                """;
        String reaching = """
                module app.uses exposing ( counted )
                import lib.rates ( Rate, twice )

                behavior counted : (base: Int) -> Rate
                let counted (base) = Rate(twice(base))
                """;

        assertThat(linked(before, after, reaching, into).library()).exists();
    }

    /** Where a field sits is what reading one is generated from. */
    @Test
    void aTypeWhoseFieldsMovedIsRefused(@TempDir Path into) {
        String before = """
                module lib.customer exposing ( Customer )

                data Customer = { id: Int, name: String }
                """;
        String after = """
                module lib.customer exposing ( Customer )

                data Customer = { name: String, id: Int }
                """;
        String reaching = """
                module app.reads exposing ( idOf )
                import lib.customer ( Customer )

                behavior idOf : (c: Customer) -> Int
                let idOf (c) = c.id
                """;

        assertThatThrownBy(() -> linked(before, after, reaching, into))
                .hasMessageContaining("another form of the type lib.customer.Customer")
                .hasMessageContaining("fields: built against (id: Int, name: String),"
                        + " offered (name: String, id: Int)");
    }

    /** Which cases a sum has is what a fork on one is generated from. */
    @Test
    void aSumGivenAnotherCaseIsRefused(@TempDir Path into) {
        String before = """
                module lib.shapes exposing ( Shape, Round, Square, made )

                data Round = { across: Int }
                data Square = { side: Int }
                data Shape = Round | Square

                behavior made : (n: Int) -> Shape
                let made (n) = if n > 0 then Round { across = n } else Square { side = n }
                """;
        String after = """
                module lib.shapes exposing ( Shape, Round, Square, Flat, made )

                data Round = { across: Int }
                data Square = { side: Int }
                data Flat
                data Shape = Round | Square | Flat

                behavior made : (n: Int) -> Shape
                let made (n) = if n > 0 then Round { across = n } else Flat
                """;
        String reaching = """
                module app.forks exposing ( sized )
                import lib.shapes ( Shape, Round, Square, made )

                behavior sized : (n: Int) -> Int
                let sized (n) = match made(n) with
                    | Round as r -> r.across
                    | Square as q -> q.side
                """;

        assertThatThrownBy(() -> linked(before, after, reaching, into))
                .hasMessageContaining("another form of the type lib.shapes.Shape");
    }

    /**
     * An object handed over is held as much as the one built here: what it was built against of a
     * third build is the same program's.
     */
    @Test
    void anObjectHandedOverBuiltAgainstAnotherFormOfAThirdIsRefused(@TempDir Path into) {
        String base = """
                module lib.base exposing ( Id )

                data Id = { value: Int }
                """;
        String rebuilt = """
                module lib.base exposing ( Id )

                data Id = { value: Int, issued: Int }
                """;
        String middle = """
                module lib.mid exposing ( numbered )
                import lib.base ( Id )

                behavior numbered : (n: Int) -> Int
                let numbered (n) = {
                    let id = Id { value = n }
                    id.value
                }
                """;
        String top = """
                module app.top exposing ( run )
                import lib.mid ( numbered )

                behavior run : (n: Int) -> Int
                let run (n) = numbered(n)
                """;
        // The middle build was built against the first form of the base, and the top against the
        // middle; the base was then rebuilt alone. The top reaches nothing of the base itself, so
        // only what the middle's object was built against can say the two disagree.
        byte[] middleObject = object(middle, ModulePath.of(Compiler.compileModules(List.of(base))));
        byte[] baseObject = object(rebuilt, null);
        CheckedProgram program = Checked.of(List.of(top),
                ModulePath.of(Compiler.compileModules(List.of(base, middle))));

        assertThatThrownBy(() -> NativeCompiler.library(program,
                        List.of(middleObject, baseObject), into))
                .hasMessageContaining("was built against another form of the type lib.base.Id");
    }

    /**
     * The program built from {@code reaching} against {@code checkedAgainst} on the path, linked
     * with the object of {@code linkedWith}.
     */
    private static NativeCompiler.Library linked(String checkedAgainst, String linkedWith,
                                                 String reaching, Path into) throws Exception {
        CheckedProgram program = Checked.of(List.of(reaching),
                ModulePath.of(Compiler.compile(checkedAgainst)));
        return NativeCompiler.library(program, List.of(object(linkedWith, null)), into);
    }

    private static byte[] object(String source, ModulePath path) {
        try {
            return NativeArtifacts.object(path == null
                    ? Checked.of(List.of(source))
                    : Checked.of(List.of(source), path));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
