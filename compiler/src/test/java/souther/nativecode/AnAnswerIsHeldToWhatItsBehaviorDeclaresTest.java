package souther.nativecode;

import org.junit.jupiter.api.Test;
import souther.compiler.Compiler;
import souther.compiler.abort.AbortKind;
import souther.compiler.meta.ModulePath;
import souther.compiler.observe.ObservedValue;
import souther.compiler.program.CheckedBehavior;
import souther.compiler.program.CheckedModule;
import souther.compiler.program.CheckedProgram;
import souther.compiler.program.CheckedRow;
import souther.compiler.program.StandsIn;
import souther.nativecode.transport.ProgramWriter;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a behavior declares of its answer ({@code ensures}) is held where the checker placed the
 * check: where the behavior answers, for one whose body is here, and where the answer crosses into
 * this object's code, for one whose answer arrives from outside. An answer that keeps it is answered
 * and one that does not ends the run with {@code EnsuresNotHeld}.
 *
 * <p>Each ending is put beside a run of the same executable that answers, for the reason the ends
 * of an {@code Int} are: an ending on its own is the absence of an answer, and the run that answers
 * is what says the ending was the rule's.
 */
class AnAnswerIsHeldToWhatItsBehaviorDeclaresTest {

    private static final long MOST = Long.MAX_VALUE;

    private static final String HELD_WHERE_IT_ANSWERS = """
            module held exposing ( shrink, bounded, doubled, idOf )

            behavior shrink : (n: Int) -> Int
                ensures notAbove = value <= n

            let shrink (n) = if n > 100 then n + 1 else n - 1

            behavior bounded : (n: Int) -> Int
                ensures notAbove = value <= n
                ensures notFarBelow = value >= n - 10

            let bounded (n) = if n < 0 then n - 20 else n - 1

            behavior doubled : (n: Int) -> Int
                ensures atLeast = value * 2 >= n

            let doubled (n) = n

            data Found = { id: Int }
            data Missing

            behavior find : (id: Int) -> Found | Missing
                ensures Found -> value.id == id

            let find (id) = if id > 0 then Found { id = id }
                else if id == 0 then Missing
                else Found { id = 0 - id }

            behavior idOf : (id: Int) -> Int
            let idOf (id) = match find(id) with
                | Found as f -> f.id
                | Missing -> 0
            """;

    private static final Fixture<Running> HELD_WHERE_IT_ANSWERS_BUILT =
            Running.fixture(HELD_WHERE_IT_ANSWERS);

    @Test
    void anAnswerThatKeepsWhatItsBehaviorDeclaresIsAnsweredAndOneThatDoesNotEndsTheRun()
            throws Exception {
        assertEndsButItsNeighbourAnswers(HELD_WHERE_IT_ANSWERS_BUILT, "shrink", 200L, 5L, 4L);
    }

    /**
     * Every rule is held, and not the first that holds: {@code notAbove} holds of nine answered for
     * ten and of twenty-five below nought answered for five below it, and {@code notFarBelow} holds
     * only of the first.
     */
    @Test
    void everyRuleIsHeldAndNotOnlyTheFirst() throws Exception {
        assertEndsButItsNeighbourAnswers(HELD_WHERE_IT_ANSWERS_BUILT, "bounded", -5L, 10L, 9L);
    }

    /**
     * A rule that leaves an {@code Int}'s range did not answer false. It did not answer, and the run
     * ends for that reason and not because the rule failed.
     */
    @Test
    void aRuleThatEndsWithoutAnAnswerEndsTheRunForItsOwnReason() throws Exception {
        Running running = HELD_WHERE_IT_ANSWERS_BUILT.get();
        CheckedProgram program = running.program();
        CheckedModule module = program.modules().getFirst();
        CheckedBehavior doubled = named(module, "doubled");

        assertThat(running.answeredOrEnded(module, doubled, given(MOST)))
                .isEqualTo(new RunOutcome.Aborted(AbortKind.REQUIRED_FORM_HAS_NO_PLACE));
        assertThat(running.answeredOrEnded(module, doubled, given(5L)))
                .isEqualTo(new RunOutcome.Answered(new ObservedValue.Integer(5)));
    }

    /**
     * A rule over a case holds only of an answer that is that case, and another answer passes it by.
     * The behavior is reached through a call from another body, which is one more way in and the
     * same place the answer is held.
     */
    @Test
    void aRuleOverACaseIsHeldOnlyWhereTheAnswerIsThatCase() throws Exception {
        Running running = HELD_WHERE_IT_ANSWERS_BUILT.get();
        CheckedProgram program = running.program();
        CheckedModule module = program.modules().getFirst();
        CheckedBehavior idOf = named(module, "idOf");

        assertThat(running.answeredOrEnded(module, idOf, given(-3L)))
                .as("an id found under another id")
                .isEqualTo(new RunOutcome.Aborted(AbortKind.ENSURES_NOT_HELD));
        assertThat(running.answeredOrEnded(module, idOf, given(3L)))
                .as("an id found under itself")
                .isEqualTo(new RunOutcome.Answered(new ObservedValue.Integer(3)));
        assertThat(running.answeredOrEnded(module, idOf, given(0L)))
                .as("nothing found, which the rule says nothing of")
                .isEqualTo(new RunOutcome.Answered(new ObservedValue.Integer(0)));
    }

    private static final String HELD_WHERE_IT_CROSSES_IN = """
            module crossing exposing ( twice, looked : Int )

            behavior lookUp : (a: Int) -> Int
                ensures notBelow = value >= a

            behavior twice : (a: Int) -> Int
                depends on lookUp
            let twice (a, lookUp) = lookUp(a) * 2

            behavior doubled : (a: Int) -> Int
            let doubled (a) = a * 2

            behavior looked = lookUp >-> doubled

            fake lookUp
                | (1) -> 21
                | _ -> 0

            example twice
                | "what the dependency answered, doubled" : (1) -> 42
            """;

    /** Linked with what the row of {@code twice} stands in with, which every run here is handed. */
    private static final Fixture<Running> HELD_WHERE_IT_CROSSES_IN_BUILT =
            Checked.fixture(HELD_WHERE_IT_CROSSES_IN).map(program -> Running.built(program,
                    List.of(), List.of(), List.of(standsIn(program.modules().getFirst(), "twice"))));

    /**
     * An answer supplied from outside is held as it crosses into a body that called for it. The
     * dependency answers nought for anything its table does not list, which keeps the rule for an
     * argument below nought and not for one above it.
     */
    @Test
    void anAnswerFromOutsideIsHeldWhereABodyCallsForIt() throws Exception {
        assertCrossingEndsButItsNeighbourAnswers("twice", 5L, -3L, 0L);
    }

    /** The same answer crossing in where a composition applies its stage. */
    @Test
    void anAnswerFromOutsideIsHeldWhereAStageAppliesIt() throws Exception {
        assertCrossingEndsButItsNeighbourAnswers("looked", 5L, -3L, 0L);
    }

    private static final String DECLARING_A_HELPER = """
            module lib.declaring exposing ( lookUp, Nat, Zero, Succ )

            data Zero
            data Succ = { prev: Nat }
            data Nat = Zero | Succ

            let depth (x: Nat): Int = match x with
                | Zero -> 0
                | Succ as s -> 1 + depth(s.prev)

            behavior lookUp : (a: Nat) -> Int
                ensures deepEnough = value >= depth(a)
            """;

    private static final String CALLING_IT = """
            module app.calling exposing ( twice )
            import lib.declaring ( lookUp, Nat, Zero, Succ )

            behavior twice : (n: Int) -> Int
                depends on lookUp
            let twice (n, lookUp) = lookUp(if n > 0 then Succ { prev = Zero } else Zero)

            fake lookUp
                | _ -> 0

            example twice
                | "nothing deep" : (0) -> 0
            """;

    /** Both modules in one build, linked with what the row of {@code twice} stands in with. */
    private static final Fixture<Running> DECLARING_AND_CALLING =
            Checked.fixture(DECLARING_A_HELPER, CALLING_IT).map(program -> Running.built(program,
                    List.of(), List.of(), List.of(standsIn(calling(program), "twice"))));

    /**
     * A rule is the module's that declares the behavior, and a helper it calls is that module's
     * copy, whichever module's code the answer crosses into.
     *
     * <p>The helper recurses, so the checker leaves the call standing rather than writing the
     * helper out into the rule, and the module whose body holds the answer to the rule carries no
     * copy of it. A rule resolved where the caller stands would reach nothing.
     */
    @Test
    void aRuleReachesTheHelpersOfTheModuleThatDeclaresIt() throws Exception {
        Running running = DECLARING_AND_CALLING.get();
        CheckedProgram program = running.program();
        String written = ProgramWriter.written(program);
        assertThat(written)
                .as("the rule calls the helper rather than holding it written out")
                .contains("\"reaches\":{\"is\":\"helper\",\"reached\":{\"is\":\"own\",\"module\":\"lib.declaring\",\"name\":\"depth\"}}");
        assertThat(written)
                .as("only the declaring module holds a copy of it")
                .contains("{\"name\":\"lib.declaring\",\"publishes\":[\"lib.declaring.Zero\"");
        assertThat(written.substring(written.indexOf("{\"name\":\"app.calling\"")))
                .as("the calling module, written last, holds none")
                .doesNotContain("\"name\":\"depth\"");
        CheckedModule calling = calling(program);
        assertThat(calling.helpers()).noneMatch(it -> it.declares().toString().contains("depth"));
        CheckedBehavior twice = named(calling, "twice");
        List<StandsIn> standIns = standsIn(calling, "twice");

        assertThat(running.answeredOrEnded(calling, twice, given(1L), standIns))
                .as("nought answered for something one deep")
                .isEqualTo(new RunOutcome.Aborted(AbortKind.ENSURES_NOT_HELD));
        assertThat(running.answeredOrEnded(calling, twice, given(0L), standIns))
                .as("nought answered for nothing deep")
                .isEqualTo(new RunOutcome.Answered(new ObservedValue.Integer(0)));
    }

    private static final String DECLARED_ELSEWHERE = """
            module lib.held exposing ( shrink )

            behavior shrink : (n: Int) -> Int
                ensures notAbove = value <= n

            let shrink (n) = if n > 100 then n + 1 else n - 1
            """;

    /**
     * {@code CALLING_IT} checked against the build of {@code DECLARING_A_HELPER}, linked with that
     * build's object and with what the row of {@code twice} stands in with.
     */
    private static final Fixture<Running> CALLING_IT_BUILT = Fixture.combine(
            checkedAgainst(CALLING_IT, DECLARING_A_HELPER), objectOf(DECLARING_A_HELPER),
            (program, declaring) -> Running.built(program, List.of(declaring), List.of(),
                    List.of(standsIn(program.modules().getFirst(), "twice"))));

    /**
     * An answer a host supplies is held wherever it crosses in, in whichever build's code that is:
     * the behavior is another build's here, and the body that calls for it is this one's.
     *
     * <p>The rule calls a helper the declaring module keeps to itself, so the calling build cannot
     * lower the rule and does not try: its document carries neither the rule nor the helper, and
     * its object holds the answer by what the declaring build's object offers.
     */
    @Test
    void anAnswerFromOutsideIsHeldWhereAnotherBuildsBodyCallsForIt() throws Exception {
        Running running = CALLING_IT_BUILT.get();
        CheckedProgram program = running.program();
        String written = ProgramWriter.written(program);
        assertThat(written).contains(
                "\"module\":\"lib.declaring\",\"name\":\"lookUp\",\"is\":\"injected\"");
        assertThat(written).contains("\"ensures\":{\"at\":\"crossing-elsewhere\"}");
        assertThat(written).as("the rule and what it calls stay with the build that declares them")
                .doesNotContain("\"name\":\"depth\"");
        CheckedModule calling = program.modules().getFirst();
        CheckedBehavior twice = named(calling, "twice");
        List<StandsIn> standIns = standsIn(calling, "twice");

        assertThat(running.answeredOrEnded(calling, twice, given(1L), standIns))
                .as("nought answered for something one deep")
                .isEqualTo(new RunOutcome.Aborted(AbortKind.ENSURES_NOT_HELD));
        assertThat(running.answeredOrEnded(calling, twice, given(0L), standIns))
                .as("nought answered for nothing deep")
                .isEqualTo(new RunOutcome.Answered(new ObservedValue.Integer(0)));
    }

    private static final String DECLARING_WHAT_A_HOST_ANSWERS = """
            module lib.outside exposing ( lookUp )

            behavior lookUp : (a: Int) -> Int
                ensures notBelow = value >= a
            """;

    private static final String STAGING_IT = """
            module app.staged exposing ( twice, looked : Int )
            import lib.outside ( lookUp )

            behavior twice : (a: Int) -> Int
                depends on lookUp
            let twice (a, lookUp) = lookUp(a) * 2

            behavior doubled : (a: Int) -> Int
            let doubled (a) = a * 2

            behavior looked = lookUp >-> doubled

            fake lookUp
                | _ -> 0

            example twice
                | "nought doubled" : (0) -> 0
            """;

    /**
     * {@code STAGING_IT} checked against the build of {@code DECLARING_WHAT_A_HOST_ANSWERS}, linked
     * with that build's object and with what the row of {@code twice} stands in with.
     */
    private static final Fixture<Running> STAGING_IT_BUILT = Fixture.combine(
            checkedAgainst(STAGING_IT, DECLARING_WHAT_A_HOST_ANSWERS),
            objectOf(DECLARING_WHAT_A_HOST_ANSWERS),
            (program, declaring) -> Running.built(program, List.of(declaring), List.of(),
                    List.of(standsIn(program.modules().getFirst(), "twice"))));

    /** The same answer of another build's behavior, crossing in where a composition here applies
     *  it as a stage. */
    @Test
    void anAnswerFromOutsideIsHeldWhereAnotherBuildsStageAppliesIt() throws Exception {
        Running running = STAGING_IT_BUILT.get();
        CheckedProgram program = running.program();
        CheckedModule staging = program.modules().getFirst();
        CheckedBehavior looked = named(staging, "looked");
        List<StandsIn> standIns = standsIn(staging, "twice");

        assertThat(running.answeredOrEnded(staging, looked, given(5L), standIns))
                .as("nought answered for five")
                .isEqualTo(new RunOutcome.Aborted(AbortKind.ENSURES_NOT_HELD));
        assertThat(running.answeredOrEnded(staging, looked, given(-3L), standIns))
                .as("nought answered for three below it")
                .isEqualTo(new RunOutcome.Answered(new ObservedValue.Integer(0)));
    }

    private static final Fixture<Running> SHRUNK = Fixture.combine(
            checkedAgainst("""
                    module app.uses exposing ( shrunk )
                    import lib.held ( shrink )

                    behavior shrunk : (n: Int) -> Int
                    let shrunk (n) = shrink(n)
                    """, DECLARED_ELSEWHERE),
            objectOf(DECLARED_ELSEWHERE),
            (program, before) -> Running.built(program, List.of(before)));

    /**
     * Another build's behavior with a body is held by that build's object, where it answers, and
     * a call from here reaches the place it is held. Nothing here runs its rule a second time.
     */
    @Test
    void anotherBuildsBehaviorIsHeldWhereThatBuildAnswersIt() throws Exception {
        Running running = SHRUNK.get();
        CheckedProgram program = running.program();

        assertThat(ProgramWriter.written(program)).contains(
                "\"module\":\"lib.held\",\"name\":\"shrink\",\"is\":\"elsewhere\"");
        assertThat(ProgramWriter.written(program)).contains("\"ensures\":{\"at\":\"callee-elsewhere\"}");
        CheckedModule module = program.modules().getFirst();
        CheckedBehavior shrunk = named(module, "shrunk");

        assertThat(running.answeredOrEnded(module, shrunk, given(200L)))
                .isEqualTo(new RunOutcome.Aborted(AbortKind.ENSURES_NOT_HELD));
        assertThat(running.answeredOrEnded(module, shrunk, given(5L)))
                .isEqualTo(new RunOutcome.Answered(new ObservedValue.Integer(4)));
    }

    /**
     * A row standing in for a behavior with a body: what it stands in with answers in the body's
     * place and holds its answer as the body would have, which a row the checker let through
     * keeps. One that does not keep it is a document no checked program writes, and the driver's
     * own tests hold it to that.
     */
    private static final String STOOD_IN_FOR_WHERE_IT_ANSWERS = """
            module standing

            behavior step : (n: Int) -> Int

            behavior shrink : (n: Int) -> Int
                depends on step
                ensures notAbove = value <= n

            let shrink (n, step) = n - step(n)

            behavior shrunk : (n: Int) -> Int
                depends on shrink
            let shrunk (n, shrink) = shrink(n)

            fake shrink
                | _ -> 0

            example shrunk
                | "nought, which is not above five" : (5) -> 0
            """;

    private static final Fixture<Running> ROWS = Running.fixture("""
            module rows

            behavior shrink : (n: Int) -> Int
                ensures notAbove = value <= n

            let shrink (n) = n - 1

            data Found = { id: Int }
            data Missing

            behavior find : (id: Int) -> Found | Missing
                ensures Found -> value.id == id

            let find (id) = if id > 0 then Found { id = id } else Missing

            behavior idOf : (id: Int) -> Int
            let idOf (id) = match find(id) with
                | Found as f -> f.id
                | Missing -> 0

            example shrink
                | "one less" : (5) -> 4

            example idOf
                | "found" : (3) -> 3
                | "missing" : (0) -> 0
            """, HELD_WHERE_IT_CROSSES_IN, STOOD_IN_FOR_WHERE_IT_ANSWERS);

    /**
     * Rows over behaviors that declare what their answers owe hold natively, the way every other row
     * does, where the answer is held at the callee and where it crosses in.
     */
    @Test
    void everyRowOverABehaviorThatDeclaresWhatItsAnswerOwesHolds() throws Exception {
        ARowHoldsWhereverItIsRunTest.assertEveryRowHolds(ROWS);
    }

    private static void assertEndsButItsNeighbourAnswers(Fixture<Running> declared,
                                                         String behavior, long ends,
                                                         long answers, long answered)
            throws Exception {
        Running running = declared.get();
        CheckedProgram program = running.program();
        CheckedModule module = program.modules().getFirst();
        CheckedBehavior reached = named(module, behavior);

        assertThat(running.answeredOrEnded(module, reached, given(ends)))
                .as("%s handed %s", behavior, ends)
                .isEqualTo(new RunOutcome.Aborted(AbortKind.ENSURES_NOT_HELD));
        assertThat(running.answeredOrEnded(module, reached, given(answers)))
                .as("%s handed %s, which is the control the ending above is read against",
                        behavior, answers)
                .isEqualTo(new RunOutcome.Answered(new ObservedValue.Integer(answered)));
    }

    /**
     * The dependency is answered by what the row's table says of it, which is the only definition
     * of it this program has; the behavior run is then handed an argument the row does not state.
     */
    private static void assertCrossingEndsButItsNeighbourAnswers(String behavior, long ends,
                                                                 long answers, long answered)
            throws Exception {
        Running running = HELD_WHERE_IT_CROSSES_IN_BUILT.get();
        CheckedProgram program = running.program();
        CheckedModule module = program.modules().getFirst();
        CheckedBehavior reached = named(module, behavior);
        List<StandsIn> standIns = standsIn(module, "twice");

        assertThat(running.answeredOrEnded(module, reached, given(ends), standIns))
                .as("%s handed %s", behavior, ends)
                .isEqualTo(new RunOutcome.Aborted(AbortKind.ENSURES_NOT_HELD));
        assertThat(running.answeredOrEnded(module, reached, given(answers), standIns))
                .as("%s handed %s, which is the control the ending above is read against",
                        behavior, answers)
                .isEqualTo(new RunOutcome.Answered(new ObservedValue.Integer(answered)));
    }

    /** What the first row of {@code behavior} stands in with, which the checker read. */
    private static List<StandsIn> standsIn(CheckedModule module, String behavior) {
        return switch (named(module, behavior).rows().getFirst().statement()) {
            case CheckedRow.WithStandIns it -> it.standsIn();
            case CheckedRow.SelfContained it -> throw new AssertionError("no stand-in: " + it);
            case CheckedRow.AnswerOwed it -> throw new AssertionError("no stand-in: " + it);
            case CheckedRow.NotReproducible it -> throw new AssertionError("not run: " + it.why());
        };
    }

    private static CheckedModule calling(CheckedProgram program) {
        return program.modules().stream()
                .filter(it -> it.name().equals("app.calling"))
                .findFirst()
                .orElseThrow();
    }

    /** {@code source} checked against the build of {@code against}, read off the path. */
    private static Fixture<CheckedProgram> checkedAgainst(String source, String against) {
        return Fixture.of(() -> ModulePath.of(Compiler.compile(against)))
                .map(path -> Checked.of(List.of(source), path));
    }

    /** The object {@code source} is built to on its own, which a run links beside the program. */
    private static Fixture<byte[]> objectOf(String source) {
        return Checked.fixture(source).map(NativeArtifacts::object);
    }

    private static CheckedBehavior named(CheckedModule module, String behavior) {
        return module.behaviors().stream()
                .filter(it -> it.name().name().equals(behavior))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no behavior " + behavior));
    }

    private static List<ObservedValue> given(long value) {
        return List.of(new ObservedValue.Integer(value));
    }
}
