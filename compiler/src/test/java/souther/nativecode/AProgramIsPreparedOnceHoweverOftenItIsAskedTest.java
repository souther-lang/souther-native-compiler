package souther.nativecode;

import org.junit.jupiter.api.Test;
import souther.compiler.observe.ObservedValue;
import souther.compiler.program.CheckedBehavior;
import souther.compiler.program.CheckedModule;
import souther.compiler.program.CheckedProgram;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A program asked many questions was compiled and linked once, before the first of them, and
 * asking builds nothing more.
 *
 * <p>What is kept was always found again, so a test asking the same program thousands of questions
 * answered every one of them correctly while it wrote the program out and generated its harness for
 * each: the temporal oracle spent fourteen seconds of CI on it (#133). Nothing a question answers
 * says so, and a count of links does not either, since the link was found each time. So the
 * building is counted here, before the questions and after them.
 */
class AProgramIsPreparedOnceHoweverOftenItIsAskedTest {

    private static final String SOURCE = """
            module prepared exposing ( doubled, lessened )

            behavior doubled : (n: Int) -> Int
            let doubled (n) = n * 2

            behavior lessened : (n: Int) -> Int
            let lessened (n) = n - 1
            """;

    private static final Fixture<Running> PREPARED = Running.fixture(SOURCE);

    @Test
    void aProgramIsCompiledAndLinkedOnceAndAskingItBuildsNothing() throws Exception {
        Running running = PREPARED.get();
        CheckedProgram program = running.program();
        CheckedModule module = program.modules().getFirst();
        NativeArtifacts.Builds before = NativeArtifacts.builds(program);

        for (int n = 0; n < 50; n++) {
            for (String name : List.of("doubled", "lessened")) {
                CheckedBehavior behavior = module.behaviors().stream()
                        .filter(it -> it.name().name().equals(name))
                        .findFirst()
                        .orElseThrow();
                long expected = name.equals("doubled") ? n * 2L : n - 1L;
                assertThat(running.answeredOrEnded(module, behavior,
                        List.of(new ObservedValue.Integer(n))))
                        .isEqualTo(new RunOutcome.Answered(new ObservedValue.Integer(expected)));
            }
        }

        // Once in the JVM, however many plans have run in it: what is compiled and linked is kept
        // for as long as it runs. Written once for each Running built of it, which is a plan's.
        assertThat(before.compilations()).as("compilations").isEqualTo(1);
        assertThat(before.links()).as("links").isEqualTo(1);
        assertThat(before.writings()).as("writings").isPositive();
        assertThat(NativeArtifacts.builds(program)).as("what a hundred questions built")
                .isEqualTo(before);
    }

    /** A Running closed has stopped every process it started, and none is left running. */
    @Test
    void aRunningClosedHasEndedEveryProcessItStarted() throws Exception {
        Running own = PREPARED.get().withStackOf(8192);
        CheckedModule module = own.program().modules().getFirst();
        CheckedBehavior doubled = module.behaviors().getFirst();
        own.answeredOrEnded(module, doubled, List.of(new ObservedValue.Integer(1)));
        List<ProcessHandle> started = own.processes();

        own.close();

        assertThat(started).isNotEmpty().noneMatch(ProcessHandle::isAlive);
    }
}
