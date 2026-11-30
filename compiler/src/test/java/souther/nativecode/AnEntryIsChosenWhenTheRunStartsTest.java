package souther.nativecode;

import org.junit.jupiter.api.Test;
import souther.compiler.observe.ObservedValue;
import souther.compiler.program.CheckedBehavior;
import souther.compiler.program.CheckedModule;
import souther.compiler.program.CheckedProgram;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What is built of a program is built once, however many entries are run and however many
 * {@link Running}s ask.
 *
 * <p>Held as a count of what was built and not as a time, so that a slow machine cannot make it
 * pass and a fast one cannot make a regression look harmless. The program is one no other test
 * builds, so the counts are its own. Both Runnings were built before the tests, from fixtures of
 * their own, so the count is read before the first question and after the last.
 */
class AnEntryIsChosenWhenTheRunStartsTest {

    private static final String SOURCE = """
            module entriesChosenLate exposing ( first, second )

            behavior first : (a: Int) -> Int
            let first (a) = a + 1

            behavior second : (a: Int, b: Int) -> Int
            let second (a, b) = a * b

            example first
                | "one" : (1) -> 2
                | "two" : (2) -> 3

            example second
                | "six" : (2, 3) -> 6
            """;

    private static final Fixture<CheckedProgram> CHOSEN = Checked.fixture(SOURCE);

    private static final Fixture<Running> FIRST = CHOSEN.map(Running::built);

    private static final Fixture<Running> SECOND = Checked.fixture(SOURCE).map(Running::built);

    /** A program compiled before the tests, so that what the test asks for is what was kept. */
    private static final Fixture<CheckedProgram> KEPT_APART = Checked.fixture(SOURCE.replace(
            "entriesChosenLate", "entriesKeptApart"));

    private static final Fixture<byte[]> KEPT_APART_OBJECT = KEPT_APART.map(NativeArtifacts::object);

    @Test
    void anyNumberOfEntriesOfOneProgramIsOneCompileAndOneLink() throws Exception {
        Running first = FIRST.get();
        CheckedProgram program = first.program();
        CheckedModule module = program.modules().stream()
                .filter(it -> it.name().equals("entriesChosenLate")).findFirst().orElseThrow();
        List<Integer> before = built(program);

        assertThat(first.answering(module, behavior(module, "first"),
                List.of(new ObservedValue.Integer(1)))).isEqualTo(new ObservedValue.Integer(2));
        assertThat(first.rowAnswering(module, behavior(module, "first"), 0, List.of()))
                .isEqualTo(new ObservedValue.Integer(2));
        assertThat(first.rowAnswering(module, behavior(module, "first"), 1, List.of()))
                .isEqualTo(new ObservedValue.Integer(3));

        // Another Running of the same program, so that what is kept is not kept by the first.
        // and of a program checked again from the same source, so that what is kept is kept by
        // what the program says and not by which object happens to hold it.
        Running second = SECOND.get();
        CheckedProgram again = second.program();
        CheckedModule moduleAgain = again.modules().stream()
                .filter(it -> it.name().equals("entriesChosenLate")).findFirst().orElseThrow();
        module = moduleAgain;
        assertThat(second.answering(module, behavior(module, "second"),
                List.of(new ObservedValue.Integer(4), new ObservedValue.Integer(5))))
                .isEqualTo(new ObservedValue.Integer(20));
        assertThat(second.rowAnswering(module, behavior(module, "second"), 0, List.of()))
                .isEqualTo(new ObservedValue.Integer(6));

        // Two Runnings of the program, and at most one compile and one link for the plan: what is
        // kept is kept for the JVM, so a plan run again compiles and links nothing.
        assertThat(before).as("compilations and links before the first question")
                .allSatisfy(it -> assertThat(it).isLessThanOrEqualTo(1));
        assertThat(built(program)).as("compilations and links after the last").isEqualTo(before);
    }

    @Test
    @BuildsInTheTest("what is kept of a build is not changed by an array handed out of it")
    void whatIsKeptIsNotChangedByAnArrayAnyoneStillHolds() throws Exception {
        CheckedProgram program = KEPT_APART.get();

        byte[] handedOut = KEPT_APART_OBJECT.get();
        byte[] before = handedOut.clone();
        java.util.Arrays.fill(handedOut, (byte) 0);
        assertThat(NativeArtifacts.object(program)).isEqualTo(before);
    }

    private static List<Integer> built(CheckedProgram program) {
        return NativeArtifacts.builtIn(FIRST, program).subList(1, 3);
    }

    private static CheckedBehavior behavior(CheckedModule module, String name) {
        return module.behaviors().stream().filter(it -> it.name().name().equals(name))
                .findFirst().orElseThrow();
    }
}
