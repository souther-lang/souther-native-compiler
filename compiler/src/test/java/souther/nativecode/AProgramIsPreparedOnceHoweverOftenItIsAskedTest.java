package souther.nativecode;

import org.junit.jupiter.api.Test;
import souther.compiler.observe.ObservedValue;
import souther.compiler.program.CheckedBehavior;
import souther.compiler.program.CheckedModule;
import souther.compiler.program.CheckedProgram;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A program asked many questions was written out, handed to a harness and linked before the first
 * of them, once, and asking builds nothing more.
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
    void aProgramIsWrittenCompiledAndLinkedOnceBeforeAnyQuestionIsAskedOfIt() throws Exception {
        Running running = PREPARED.get();
        CheckedProgram program = running.program();
        CheckedModule module = program.modules().getFirst();
        List<Integer> before = built(program);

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

        assertThat(before).as("writings, compilations and links before the first question")
                .containsExactly(1, 1, 1);
        assertThat(built(program)).as("writings, compilations and links after the last")
                .isEqualTo(before);
    }

    private static List<Integer> built(CheckedProgram program) {
        return List.of(NativeArtifacts.writingsOf(program), NativeArtifacts.compilationsOf(program),
                NativeArtifacts.linksOf(program));
    }
}
