package souther.nativecode;

import org.junit.jupiter.api.Test;
import souther.compiler.Compiler;
import souther.compiler.jvm.ClassFileImage;
import souther.compiler.meta.ModulePath;
import souther.compiler.program.CheckedProgram;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A value of a type another build declares is read by that build's object: how a declaration is
 * read is its build's, and for a type built from fields that build is also the one running the
 * clauses and so the one that can say which of them did not hold.
 *
 * <p>The constructor another build calls says only that a clause did not hold, which is what a body
 * is told. A document is told which, and where: the issue carries the type, its module and the
 * clause's name, at the path of the value inside the document being read here. So what crosses is
 * the reading itself, and the two objects are linked here to put that to the run — including a
 * case the declaring module keeps, which this build cannot name and reads through a sum it can.
 */
class AValueOfATypeAnotherBuildDeclaresIsReadThereTest {

    private static final String BUILT_BEFORE = """
            module lib.money exposing ( Money, Price, Open, Closed, Door, Settled )

            data Money = Int
                invariant notNegative = value >= 0

            data Price = { amount: Money }

            data Closed
            data Open = { since: Money }
            data Door = Open | Closed

            data Waived = { reason: Money }
            data Settled = Closed | Waived
            """;

    private static final String READING = """
            module app.order exposing ( Order )
            import lib.money ( Money, Price, Door, Settled )

            data Order = { price: Price, door: Door, settled: Settled, count: Int }
                invariant counted = count > 0
            """;

    private static final Fixture<CheckedProgram> BUILT_BEFORE_CHECKED = Checked.fixture(BUILT_BEFORE);

    /** {@link #READING}, checked against what {@link #BUILT_BEFORE} publishes. */
    private static final Fixture<CheckedProgram> READING_CHECKED = Fixture.of(() -> {
        Map<String, ClassFileImage> published = Compiler.compile(BUILT_BEFORE);
        return Checked.of(List.of(READING), ModulePath.of(published));
    });

    private static final Fixture<Path> READING_BUILT = Fixture.combine(READING_CHECKED,
            BUILT_BEFORE_CHECKED.map(NativeArtifacts::object),
            (program, object) -> NativeArtifacts.executable(program,
                    List.of(new NativeArtifacts.Bytes(object)), harness()));

    private static final Fixture<Set<String>> READING_DEFINED =
            READING_CHECKED.map(program -> NativeArtifacts.built(program).defined());

    private static final Fixture<Set<String>> BUILT_BEFORE_DEFINED =
            BUILT_BEFORE_CHECKED.map(program -> NativeArtifacts.built(program).defined());

    @Test
    void aValueOfATypeAnotherBuildDeclaresIsReadByThatBuild() throws Exception {
        String said = AValueIsReadFromTheFormItIsWrittenInTest.ran(READING_BUILT.get());

        assertThat(said).isEqualTo("""
                whole: value {"price":{"amount":3},"door":{"type":"Open","since":2},"settled":{"type":"Waived","reason":1},"count":1}
                theirs: issues [@/price/amount out_of_range key=out_of_range.non_negative {"actual":{"int":-1},"min":{"int":0}}] [@/door/since out_of_range key=out_of_range.non_negative {"actual":{"int":-2},"min":{"int":0}}] [@/settled/reason out_of_range key=out_of_range.non_negative {"actual":{"int":-3},"min":{"int":0}}]
                ours: issues [@ invariant_violation {"clause":{"string":"counted"},"module":{"string":"app.order"},"type":{"string":"Order"}}]
                """);
    }

    private static String harness() {
        return new Decoding().type("app.order", "Order")
                .row("whole", "Order", """
                        {"price":{"amount":3},"door":{"type":"Open","since":2},\
                        "settled":{"type":"Waived","reason":1},"count":1}""")
                .row("theirs", "Order", """
                        {"price":{"amount":-1},"door":{"type":"Open","since":-2},\
                        "settled":{"type":"Waived","reason":-3},"count":0}""")
                .row("ours", "Order", """
                        {"price":{"amount":1},"door":{"type":"Closed"},\
                        "settled":{"type":"Closed"},"count":0}""")
                .harness();
    }

    /**
     * What reads a value of a type is that type's build's, and no copy of it: a set of alternatives
     * and a unit, which run no clause, as much as a type built from fields.
     */
    @Test
    void theReaderOfATypeIsDefinedByTheBuildThatDeclaresIt() throws Exception {
        Set<String> here = READING_DEFINED.get();
        Set<String> there = BUILT_BEFORE_DEFINED.get();

        List<String> theirs = List.of(reader("lib.money", "Money"), reader("lib.money", "Price"),
                reader("lib.money", "Open"), reader("lib.money", "Waived"),
                reader("lib.money", "Closed"), reader("lib.money", "Door"),
                reader("lib.money", "Settled"));
        assertThat(there).containsAll(theirs);
        assertThat(here).doesNotContainAnyElementsOf(theirs);
        assertThat(here).contains(reader("app.order", "Order"));
    }

    private static String reader(String module, String name) {
        return Running.PREFIX + "souther" + Running.ABI + "." + module + "$read$" + name;
    }
}
