package souther.nativecode.transport;

import souther.nativecode.BuildsInTheTest;
import souther.nativecode.Fixture;
import souther.nativecode.Checked;
import org.junit.jupiter.api.Test;
import souther.compiler.program.CheckedProgram;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import souther.nativecode.Repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnAdditionCrossesAsWhatTheCheckerSettledTest {

    private static final String ADDING = """
            module calculation exposing ( add )

            behavior add : (a: Int, b: Int) -> Int

            let add (a, b) = a + b
            """;

    private static final Fixture<CheckedProgram> ADDING_BUILT = Checked.fixture(ADDING);

    /**
     * The document the driver is tested against is this one. Written to a file the Rust half reads
     * as a fixture rather than described there again, so the two halves meet at something one of
     * them produced instead of at two readings of the same prose.
     */
    private static final Path FIXTURE =
            Repository.file("native", "crates", "compiler", "tests", "adding.transport.json");

    @Test
    void anAdditionOfTwoParametersCrossesAsABinaryOverTwoReads() throws Exception {
        String written = ProgramWriter.written(ADDING_BUILT.get());

        assertThat(written).isEqualTo("""
                {"transport":36,"declarations":[],\
                "behaviors":[{"module":"calculation","name":"add","is":"body",\
                "parameters":{"named":[{"name":"a","input":{"is":"scalar","scalar":"INT"}},\
                {"name":"b","input":{"is":"scalar","scalar":"INT"}}]},\
                "output":{"is":"scalar","scalar":"INT"},"ensures":{"at":"none"},"requirements":[]}],\
                "modules":[{"name":"calculation","publishes":[],"helpers":[],"values":[],"entries":[],\
                "definitions":[{"is":"body","declared":"calculation.add","parameters":["a","b"],\
                "publication":"published",\
                "body":{"core":"binary","op":"ADD","reading":{"is":"astheystand"},"ordering":null,\
                "left":{"core":"read","binding":0,"type":{"prim":"INT"},"aborts":[]},\
                "right":{"core":"read","binding":1,"type":{"prim":"INT"},"aborts":[]},\
                "type":{"prim":"INT"},"aborts":["REQUIRED_FORM_HAS_NO_PLACE"]}}],"examples":[],"unreproducible":[],\
                "copies":{"provides":[],"requires":[]}}]}""");
    }

    private static final Fixture<CheckedProgram> RENAMED = Checked.fixture("""
                module calculation exposing ( add )

                behavior add : (augend: Int, addend: Int) -> Int

                let add (a, b) = a + b
                """);

    /**
     * A parameter crosses under the name the signature gives it, and not under the one the
     * {@code let} binds it to: the two correspond by place and may differ, and the signature's is
     * the one a host is told. The body still says its own.
     */
    @Test
    void aParameterCrossesUnderTheNameItsSignatureGivesIt() throws Exception {
        String written = ProgramWriter.written(RENAMED.get());

        assertThat(written).contains("""
                "parameters":{"named":[{"name":"augend","input":{"is":"scalar","scalar":"INT"}},\
                {"name":"addend","input":{"is":"scalar","scalar":"INT"}}]}""");
        assertThat(written).contains("\"parameters\":[\"a\",\"b\"]");
    }

    private static final Fixture<CheckedProgram> COMPOSED = Checked.fixture("""
                module calculation exposing ( add, doubledSum : Int )

                behavior add : (a: Int, b: Int) -> Int
                let add (a, b) = a + b

                behavior double : (n: Int) -> Int
                let double (n) = n * 2

                behavior doubledSum = add >-> double
                """);

    /** A composition declares no parameters, and takes what it takes in order and unnamed. */
    @Test
    void aCompositionCrossesWithItsInputsInOrderAndUnnamed() throws Exception {
        String written = ProgramWriter.written(COMPOSED.get());

        assertThat(written).contains("""
                "name":"doubledSum","is":"composed",\
                "parameters":{"positional":[{"is":"scalar","scalar":"INT"},{"is":"scalar","scalar":"INT"}]}""");
    }

    /** What the driver compiles is what this writer wrote, and not a second thing like it. */
    @Test
    void theFixtureTheDriverIsTestedAgainstIsWhatThisWrites() throws Exception {
        assertThat(Files.readString(FIXTURE, StandardCharsets.UTF_8).strip())
                .isEqualTo(ProgramWriter.written(ADDING_BUILT.get()));
    }

    private static final Fixture<CheckedProgram> DEMO = Checked.fixture("""
                module demo

                data Inner = Int
                data Token = { held: Inner }

                behavior ignore : (token: Token) -> Int
                let ignore (token) = 42
                """);

    /**
     * A type nothing in a body names still has to be in the document.
     *
     * <p>It is named by a signature and by nothing else, so it is found while the behaviors are
     * being written — after the declarations would be finished, if the two were finished one at a
     * time. The document would then name a type it says nothing about.
     */
    @Test
    void aTypeOnlyASignatureNamesIsStillDeclared() throws Exception {
        String written = ProgramWriter.written(DEMO.get());

        assertThat(written).contains("{\"name\":\"token\",\"input\":{\"is\":\"nominal\",\"named\":{\"is\":\"declared\",\"declared\":\"demo.Token\"}}}");
        assertThat(written).contains(
                "{\"module\":\"demo\",\"name\":\"Token\",\"by\":\"amodule\",\"is\":\"product\"");
        // And what that one holds, which nothing but its declaration names: found while the
        // declarations were being written, after the behaviors were finished.
        assertThat(written).contains(
                "{\"module\":\"demo\",\"name\":\"Inner\",\"by\":\"amodule\",\"is\":\"newtype\"");
    }

    private static final Fixture<CheckedProgram> TEMPORAL = Checked.fixture("""
                module calculation

                behavior opening : (a: Int) -> Date

                let opening (a) = Date("2026-04-01")

                behavior closing : (a: Int) -> Instant

                let closing (a) = Instant("2026-04-01T09:30:00.5Z")

                behavior clock : (a: Int) -> Time

                let clock (a) = Time("09:30:15")

                behavior meeting : (a: Int) -> DateTime

                let meeting (a) = DateTime("2026-04-01T09:30")
                """);

    /**
     * A temporal literal crosses as the count the checker read it as, and not as the text it was
     * written as: text handed over would be read again on the other side, and whether the two
     * readings agree would be a question for every literal.
     */
    @Test
    void aTemporalLiteralCrossesAsTheCountTheCheckerReadItAs() throws Exception {
        CheckedProgram program = TEMPORAL.get();

        String written = ProgramWriter.written(program);

        long day = LocalDate.parse("2026-04-01").toEpochDay();
        long second = LocalDateTime.parse("2026-04-01T09:30").toEpochSecond(ZoneOffset.UTC);
        assertThat(written).contains("{\"core\":\"temporal\",\"count\":" + day
                + ",\"nano\":0,\"type\":{\"prim\":\"DATE\"},");
        assertThat(written).contains("{\"core\":\"temporal\",\"count\":"
                + Instant.parse("2026-04-01T09:30:00.5Z").getEpochSecond()
                + ",\"nano\":500000000,\"type\":{\"prim\":\"INSTANT\"},");
        assertThat(written).contains("{\"core\":\"temporal\",\"count\":" + (9 * 3600 + 30 * 60 + 15)
                + ",\"nano\":0,\"type\":{\"prim\":\"TIME\"},");
        assertThat(written).contains("{\"core\":\"temporal\",\"count\":" + second
                + ",\"nano\":0,\"type\":{\"prim\":\"DATETIME\"},");
    }

    /**
     * Which text is a temporal is the language's grammar ({@code souther.temporal.TemporalText}), and a
     * spelling {@code java.time} reads and that grammar does not is refused in source as it is at a
     * boundary: a year padded past four digits, a point with no digits after it, a fraction of
     * nought, a lower-case {@code t}. So a literal and the text a boundary reads are one grammar
     * (#116).
     */
    @Test
    @BuildsInTheTest("programs the checker refuses")
    void aSpellingTheLanguageDoesNotAdmitIsRefusedInSource() {
        for (String definition : List.of(
                "let a (n) = Date(\"+010000-01-01\")",
                "let b (n) = Time(\"09:30:00.\")",
                "let b (n) = Time(\"09:30:00.000\")",
                "let c (n) = DateTime(\"2026-07-01t09:30\")",
                "let c (n) = DateTime(\"2026-07-01T09:30:00.000\")",
                "let d (n) = Instant(\"2026-07-01T00:00:00.Z\")")) {
            assertThatThrownBy(() -> literalsOver(definition + "\n"))
                    .as(definition)
                    .hasMessageContaining("E1322");
        }
    }

    private static String literalsOver(String definitions) {
        return ProgramWriter.written(Checked.of(List.of("""
                module spelling

                behavior a : (n: Int) -> Date
                behavior b : (n: Int) -> Time
                behavior c : (n: Int) -> DateTime
                behavior d : (n: Int) -> Instant

                """ + definitions)));
    }
}
