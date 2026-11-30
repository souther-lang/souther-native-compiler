package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.compiler.Compiler;
import souther.compiler.jvm.ClassFileImage;
import souther.compiler.meta.ModulePath;
import souther.compiler.program.CheckedProgram;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * An object linked with another build's is held to what it was built against of that build
 * (issue #172), from the documents the checker writes to the link the driver makes.
 *
 * <p>Which facts are recorded and how two records are held to each other is the driver's
 * (`linkage`), tested there over documents written for the purpose. What only a real compile shows
 * is here: that a declaration written by its own build and by a build reaching it projects to one
 * record, for every kind of declaration and copy, and that the link holds the objects handed over
 * as well as the one built.
 */
@BuildsInTheTest("what a link of objects built against each other is held to")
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

    /** {@code LOOKUP} with an `ensures` added and rebuilt alone. */
    private static final String LOOKUP_ENSURING = """
            module lib.lookup exposing ( lookup )

            behavior lookup : (n: Int) -> Int
                ensures notAbove = value <= n
            """;

    /** The caller, built before the `ensures` was added. */
    private static final Fixture<CheckedProgram> CALCULATING_BUILT =
            checkedAgainst(CALCULATING, LOOKUP);

    private static final Fixture<byte[]> LOOKUP_ENSURING_OBJECT = objectOf(LOOKUP_ENSURING);

    /**
     * The case the issue names: an `ensures` added to a behavior a host implements, and the module
     * rebuilt alone. The caller holds an answer a host gives to it, so the caller built before
     * holds nothing.
     */
    @Test
    void aCallerBuiltBeforeAnEnsuresWasAddedIsRefused(@TempDir Path into) throws Exception {
        CheckedProgram program = CALCULATING_BUILT.get();
        byte[] rebuilt = LOOKUP_ENSURING_OBJECT.get();

        assertThatThrownBy(() -> NativeCompiler.library(program, List.of(rebuilt), into))
                .hasMessageContaining("was built against another form of the behavior"
                        + " lib.lookup.lookup than")
                .hasMessageContaining("answer held by: built against nothing, offered who calls");
    }

    private static final String RULES_BEFORE = """
            module lib.rules exposing ( Rate, Customer, Shape, Round, Square, Priced, made,
                                        twice, staged : Int, threshold, doubled, unused )

            data Rate = Int
                invariant notNegative = value >= 0
            data Customer = { id: Int, name: String }
            data Round = { across: Int }
            data Square = { side: Int }
            data Shape = Round | Square
            data Priced = { price: Int }
                invariant priced = price >= 0

            let threshold = 100
            let doubled (n: Int) : Int = n * 2
            let unused (n: Int) : Int = n + 1

            behavior made : (n: Int) -> Shape
            let made (n) = if n > 0 then Round { across = n } else Square { side = n }

            behavior twice : (a: Int) -> Int
                ensures grows = value >= a
            let twice (a) = a * 2

            behavior stepOne : (n: Int) -> Int
            let stepOne (n) = n + 1

            behavior stepTwo : (n: Int) -> Int
            let stepTwo (n) = n * 2

            behavior staged = stepOne >-> stepTwo
            """;

    private static final String RULES_AFTER = RULES_BEFORE
            .replace("invariant notNegative = value >= 0", "invariant notNegative = value >= 1")
            .replace("let unused (n: Int) : Int = n + 1", "let unused (n: Int) : Int = n + 2")
            .replace("else Square { side = n }", "else Square { side = n + 1 }")
            .replace("let stepTwo (n) = n * 2", "let stepTwo (n) = n + n")
            .replace("""
                    behavior twice : (a: Int) -> Int
                        ensures grows = value >= a
                    let twice (a) = a * 2""", """
                    behavior twice : (b: Int) -> Int
                        ensures grows = value >= b + 0
                    let twice (b) = b + b""");

    private static final String REACHING_RULES = """
            module app.uses exposing ( Order, counted, idOf, sized, judged, run : Int )
            import lib.rules ( Rate, Customer, Shape, Round, Square, Priced, made, twice,
                               staged, threshold, doubled )

            data Order = { ...Priced, count: Int }

            behavior counted : (base: Int) -> Rate
            let counted (base) = Rate(twice(base))

            behavior idOf : (c: Customer) -> Int
            let idOf (c) = c.id

            behavior sized : (n: Int) -> Int
            let sized (n) = match made(n) with
                | Round as r -> r.across
                | Square as q -> q.side

            behavior judged : (n: Int) -> Bool
            let judged (n) = doubled(n) >= threshold

            behavior addOne : (n: Int) -> Int
            let addOne (n) = n + 1

            behavior run = staged >-> addOne
            """;

    /** The reaching program, checked against the build as it was before it changed. */
    private static final Fixture<CheckedProgram> REACHING_RULES_BUILT =
            checkedAgainst(REACHING_RULES, RULES_BEFORE);

    /** The object of the build as it is after it changed, which the link is handed. */
    private static final Fixture<byte[]> RULES_AFTER_OBJECT = objectOf(RULES_AFTER);

    /**
     * Every kind of declaration and copy reached, a body and a composition among them, in a build
     * changed only where nothing generated elsewhere reads it: a body, a clause's condition, a
     * parameter's name, a helper nothing copied. Linking at all says that each declaration projects alike from the build that owns it
     * and the build that reaches it; refused, the message says which did not.
     */
    @Test
    void aBuildChangedOnlyWhereNothingElsewhereReadsItLinks(@TempDir Path into) throws Exception {
        assertThat(RULES_AFTER).as("every change was made")
                .contains("value >= 1", "n + 2", "side = n + 1", "b + b", "n + n");
        CheckedProgram program = REACHING_RULES_BUILT.get();

        // Linking says nothing of a declaration the program did not carry: each kind is among what
        // it was built against, the composition as one.
        String document = souther.nativecode.transport.ProgramWriter.written(program);
        assertThat(document).contains(
                "{\"module\":\"lib.rules\",\"name\":\"staged\",\"is\":\"elsewhere\","
                        + "\"parameters\":{\"positional\":",
                "\"name\":\"made\",\"is\":\"elsewhere\"",
                "\"name\":\"Customer\",\"by\":\"onthepath\"",
                "\"name\":\"Shape\",\"by\":\"onthepath\"",
                "\"name\":\"Rate\",\"by\":\"onthepath\"");
        assertThat(NativeCompiler.library(program, List.of(RULES_AFTER_OBJECT.get()), into)
                .library()).exists();
    }

    private static final String BASE = """
            module lib.base exposing ( Id )

            data Id = { value: Int }
            """;

    private static final String BASE_REBUILT = """
            module lib.base exposing ( Id )

            data Id = { value: Int, issued: Int }
            """;

    private static final String MIDDLE = """
            module lib.mid exposing ( numbered )
            import lib.base ( Id )

            behavior numbered : (n: Int) -> Int
            let numbered (n) = {
                let id = Id { value = n }
                id.value
            }
            """;

    private static final String TOP = """
            module app.top exposing ( run )
            import lib.mid ( numbered )

            behavior run : (n: Int) -> Int
            let run (n) = numbered(n)
            """;

    // The middle build was built against the first form of the base, and the top against the
    // middle; the base was then rebuilt alone. The top reaches nothing of the base itself, so
    // only what the middle's object was built against can say the two disagree.
    private static final Fixture<Map<String, ClassFileImage>> BASE_CLASSES =
            Fixture.of(() -> Compiler.compile(BASE));

    private static final Fixture<byte[]> MIDDLE_OBJECT = BASE_CLASSES.map(baseClasses ->
            NativeArtifacts.object(Checked.of(List.of(MIDDLE), ModulePath.of(baseClasses))));

    private static final Fixture<byte[]> BASE_REBUILT_OBJECT = objectOf(BASE_REBUILT);

    private static final Fixture<CheckedProgram> TOP_BUILT = BASE_CLASSES.map(baseClasses -> {
        Map<String, ClassFileImage> onThePath = new HashMap<>(baseClasses);
        onThePath.putAll(Compiler.compileModules(List.of(MIDDLE), ModulePath.of(baseClasses)));
        return Checked.of(List.of(TOP), ModulePath.of(onThePath));
    });

    /**
     * An object handed over is held as much as the one built here: what it was built against of a
     * third build is the same program's.
     */
    @Test
    void anObjectHandedOverBuiltAgainstAnotherFormOfAThirdIsRefused(@TempDir Path into)
            throws Exception {
        byte[] middleObject = MIDDLE_OBJECT.get();
        byte[] baseObject = BASE_REBUILT_OBJECT.get();
        CheckedProgram program = TOP_BUILT.get();

        assertThatThrownBy(() -> NativeCompiler.library(program,
                        List.of(middleObject, baseObject), into))
                .hasMessageContaining("was built against another form of the type lib.base.Id");
    }

    /** {@code reaching} checked against the build of {@code checkedAgainst}, read off the path. */
    private static Fixture<CheckedProgram> checkedAgainst(String reaching, String checkedAgainst) {
        return Fixture.of(() -> ModulePath.of(Compiler.compile(checkedAgainst)))
                .map(path -> Checked.of(List.of(reaching), path));
    }

    /**
     * The object {@code source} is built to on its own, which a link is handed beside the program:
     * what the program was checked against is said apart, so the two may differ on purpose.
     */
    private static Fixture<byte[]> objectOf(String source) {
        return Checked.fixture(source).map(NativeArtifacts::object);
    }
}
