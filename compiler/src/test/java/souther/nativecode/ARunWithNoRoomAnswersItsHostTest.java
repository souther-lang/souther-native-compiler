package souther.nativecode;

import org.junit.jupiter.api.Test;
import souther.compiler.observe.ObservedValue;
import souther.compiler.program.CheckedBehavior;
import souther.compiler.program.CheckedModule;
import souther.compiler.program.CheckedProgram;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run that had no room to work an exact answer out answers {@code RUN_NO_ROOM} to its host, from
 * wherever generated code asked for the answer, and goes on answering the next question.
 *
 * <p>No input a test can afford brings the runtime to that: ordering two {@code Rational}s runs out
 * of room only for two values that close at exponents that far apart. So the runtime's answer is
 * stood in for, the program's calls of one function pointed at a C function answering what the
 * runtime would, and what is held is what generated code does with it: an order, a sort and an
 * extreme of a list all end the run as {@code RUN_NO_ROOM}, an equality asks no order and answers,
 * and a site whose contract names a reason ends for that reason only where there was no place for
 * the answer, never where there was no room to work it out.
 *
 * <p>One executable for all of it: the stand-ins are linked once, and every question is asked of
 * the one run, so each after the first is asked of a run that has already answered no room.
 */
class ARunWithNoRoomAnswersItsHostTest {

    private static final String ROOMY = """
            module roomy

            behavior less : (a: Int, b: Int, c: Int, d: Int) -> Bool
            let less (a, b, c, d) = a / b < c / d

            behavior compared : (a: Int, b: Int, c: Int, d: Int) -> Int
            let compared (a, b, c, d) = Rational.compare(a / b, c / d)

            behavior sorted : (a: Int, b: Int, c: Int) -> Int
            let sorted (a, b, c) = List.length(List.sort([a / 3, b / 3, c / 3]))

            behavior greatest : (a: Int, b: Int, c: Int) -> Bool
            let greatest (a, b, c) = match List.max([a / 3, b / 3, c / 3]) with
                | Some r -> true
                | None -> false

            behavior same : (a: Int, b: Int, c: Int, d: Int) -> Bool
            let same (a, b, c, d) = a / b == c / d

            behavior held : (a: Int, b: Int, c: Int, d: Int) -> Bool
            let held (a, b, c, d) = List.contains(a / b, [c / d])

            behavior rounded : (a: Int, b: Int) -> Int
            let rounded (a, b) = Rational.toInt(HALF_UP, a / b)
            """;

    /** What `souther_rational_compare` and `souther_rational_to_int` answer where there was no
     * room: `SETTLED_NO_ROOM`. Both take two addresses and room for a word. */
    private static final String NO_ROOM = "return 2;";

    private static final String PARAMETERS = "const void *a, const void *b, int64_t *c";

    private static final RunOutcome RAN_OUT = new RunOutcome.RanOutOfRoom();

    /**
     * An order, a sort and an extreme each end the run as {@code RUN_NO_ROOM}, an equality asks no
     * order and answers from the run that has just ended four times, and a rounding whose contract
     * names a reason ends as no room where there was no room, not for that reason, which it ends
     * for where there was no place ({@code ARationalAnswersWhatTheJvmAnswersTest}).
     */
    @Test
    void whatHadNoRoomAnswersThatAndTheRunGoesOn() throws Exception {
        CheckedProgram program = Checked.of(List.of(ROOMY));
        Running running = Running.of(program)
                .withRuntimeStandIn("souther_rational_compare", PARAMETERS, "uint8_t", NO_ROOM)
                .withRuntimeStandIn("souther_rational_to_int", PARAMETERS, "uint8_t", NO_ROOM);

        assertThat(outcome(program, running, "less", 1, 2, 1, 3)).isEqualTo(RAN_OUT);
        assertThat(outcome(program, running, "compared", 1, 2, 1, 3)).isEqualTo(RAN_OUT);
        assertThat(outcome(program, running, "sorted", 3, 1, 2)).isEqualTo(RAN_OUT);
        assertThat(outcome(program, running, "greatest", 3, 1, 2)).isEqualTo(RAN_OUT);
        assertThat(outcome(program, running, "rounded", 1, 2)).isEqualTo(RAN_OUT);
        assertThat(outcome(program, running, "same", 1, 2, 2, 4)).isEqualTo(truth(true));
        assertThat(outcome(program, running, "same", 1, 2, 1, 3)).isEqualTo(truth(false));
        assertThat(outcome(program, running, "held", 1, 2, 2, 4)).isEqualTo(truth(true));
    }

    private static RunOutcome truth(boolean value) {
        return new RunOutcome.Answered(new ObservedValue.Bool(value));
    }

    private static RunOutcome outcome(CheckedProgram program, Running running, String behavior,
                                      long... handed) throws Exception {
        CheckedModule module = program.modules().getFirst();
        CheckedBehavior reached = module.behaviors().stream()
                .filter(it -> it.name().name().equals(behavior))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no behavior " + behavior));
        List<ObservedValue> inputs = java.util.Arrays.stream(handed)
                .<ObservedValue>mapToObj(ObservedValue.Integer::new)
                .toList();
        return running.answeredOrEnded(module, reached, inputs);
    }
}
