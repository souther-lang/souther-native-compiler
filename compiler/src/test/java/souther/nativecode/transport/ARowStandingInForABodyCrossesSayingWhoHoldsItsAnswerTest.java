package souther.nativecode.transport;

import org.junit.jupiter.api.Test;
import souther.compiler.program.CheckedProgram;
import souther.nativecode.Fixture;
import souther.compiler.Compiler;
import souther.compiler.meta.ModulePath;
import souther.nativecode.Checked;
import souther.nativecode.Repository;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A row that stands in for a behavior with a body crosses with where that body's answer is held,
 * in the row's own build and in another: what the row stands in with answers in the body's place,
 * and the driver reads off the dependency's target that it owes what the body owed.
 *
 * <p>The two documents are the fixtures the driver's own tests alter by hand. A row whose stand-in
 * answers what the dependency's rule refuses is one the checker does not let a program state, so no
 * program checked here reaches it, and the driver is held to it from these.
 */
class ARowStandingInForABodyCrossesSayingWhoHoldsItsAnswerTest {

    private static final String DECLARING = """
            module lib.held exposing ( shrink, shrunk )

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

    private static final Fixture<CheckedProgram> DECLARING_BUILT = Checked.fixture(DECLARING);

    private static final String STANDING_IN_FROM_ANOTHER_BUILD = """
            module app.uses exposing ( used )
            import lib.held ( shrink )

            behavior used : (n: Int) -> Int
                depends on shrink
            let used (n, shrink) = shrink(n)

            fake shrink
                | _ -> 0

            example used
                | "nought, which is not above five" : (5) -> 0
            """;

    private static final Path HERE =
            Repository.file("native", "crates", "compiler", "tests", "standing_in.transport.json");

    private static final Path ELSEWHERE = Repository.file("native", "crates", "compiler", "tests",
            "standing_in_elsewhere.transport.json");

    private static String declaring() throws Exception {
        return ProgramWriter.written(DECLARING_BUILT.get());
    }

    private static final Fixture<CheckedProgram> STANDING_IN_FROM_ANOTHER_BUILD_BUILT =
            Fixture.of(() -> ModulePath.of(Compiler.compile(DECLARING))).map(path ->
                    Checked.of(List.of(STANDING_IN_FROM_ANOTHER_BUILD), path));

    private static String standingInFromAnotherBuild() throws Exception {
        return ProgramWriter.written(STANDING_IN_FROM_ANOTHER_BUILD_BUILT.get());
    }

    @Test
    void theDependencyOfTheRowsOwnBuildIsHeldWhereItAnswers() throws Exception {
        assertThat(declaring()).contains("\"name\":\"shrink\",\"is\":\"body\"")
                .contains("\"ensures\":{\"at\":\"callee\",\"contract\":");
        assertThat(Files.readString(HERE, StandardCharsets.UTF_8).strip()).isEqualTo(declaring());
    }

    @Test
    void theDependencyOfAnotherBuildIsHeldWhereThatBuildAnswersIt() throws Exception {
        assertThat(standingInFromAnotherBuild())
                .contains("\"module\":\"lib.held\",\"name\":\"shrink\",\"is\":\"elsewhere\"")
                .contains("\"ensures\":{\"at\":\"callee-elsewhere\"}");
        assertThat(Files.readString(ELSEWHERE, StandardCharsets.UTF_8).strip())
                .isEqualTo(standingInFromAnotherBuild());
    }
}
