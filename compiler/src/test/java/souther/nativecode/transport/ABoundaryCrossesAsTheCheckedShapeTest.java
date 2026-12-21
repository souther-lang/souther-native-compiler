package souther.nativecode.transport;

import souther.compiler.program.CheckedProgram;
import souther.nativecode.Fixture;
import souther.nativecode.Checked;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a behavior's boundary and a declaration's fields carry crosses as the checker settled it.
 *
 * <p>Not the type alone. How a value is written depends on where it stands, and the checker has
 * already answered that for every position a boundary has: what an answer leaves as, what a field
 * carries, and how a set of alternatives travels. A reader on the far side given only the types
 * would have to answer it again, which is the one thing the program API is there to spare it.
 */
class ABoundaryCrossesAsTheCheckedShapeTest {

    private static final String SHOP = """
            module shop exposing ( openDoor, hold, bill, lengthOf, Door, Open, Closed, Phase, Pending, Holder,
                Issued, UnknownSku, NotFound )

            data Closed
            data Open = { since: Int }
            data Door = Open | Closed
            data Phase = Pending | Closed
            data Holder = { state: Closed, note: String?, phase: Phase }

            data Issued = { amount: Int }

            behavior openDoor : (n: Int) -> Door
                constructs Open

            let openDoor (n) = if n > 0 then Open { since = n } else Closed

            behavior hold : (n: Int) -> Holder
                constructs Holder

            let hold (n) = Holder { state = Closed, note = None, phase = Pending }

            behavior bill : (n: Int) -> Issued | UnknownSku
                constructs Issued

            let bill (n) = if n > 0 then Issued { amount = n } else UnknownSku

            behavior lengthOf : (n: Int) -> Int | NotFound

            let lengthOf (n) = if n > 0 then n else NotFound
            """;

    private static final Fixture<CheckedProgram> SHOP_BUILT = Checked.fixture(SHOP);

    private static String written() throws Exception {
        return ProgramWriter.written(SHOP_BUILT.get());
    }

    @Test
    void anAnswerOfADeclaredTypeCrossesAsTheNominalShapeTheCheckerSettled() throws Exception {
        assertThat(written()).contains(
                "\"name\":\"openDoor\",\"is\":\"body\",\"parameters\":{\"named\":[{\"name\":\"n\",\"input\":{\"is\":\"scalar\",\"scalar\":\"INT\"}}]},"
                        + "\"output\":{\"is\":\"nominal\",\"named\":{\"is\":\"declared\",\"declared\":\"shop.Door\"}},"
                        + "\"ensures\":{\"at\":\"none\"},\"requirements\":[]}");
    }

    @Test
    void aFieldCarriesItsCodecShapeWithItsName() throws Exception {
        assertThat(written()).contains(
                "\"name\":\"Holder\",\"by\":\"amodule\",\"is\":\"product\",\"fields\":["
                        + "{\"name\":\"state\",\"binding\":0,\"codec\":{\"is\":\"named\",\"named\":{\"is\":\"declared\",\"declared\":\"shop.Closed\"}}},"
                        + "{\"name\":\"note\",\"binding\":1,\"codec\":{\"is\":\"optionof\","
                        + "\"present\":{\"is\":\"scalar\",\"scalar\":\"STRING\"}}},"
                        + "{\"name\":\"phase\",\"binding\":2,\"codec\":{\"is\":\"named\",\"named\":{\"is\":\"declared\",\"declared\":\"shop.Phase\"}}}]");
    }

    @Test
    void aSumCarriesTheFormItsAlternativesTravelIn() throws Exception {
        String written = written();

        assertThat(written).contains(
                "\"name\":\"Door\",\"by\":\"amodule\",\"is\":\"sum\",\"cases\":["
                        + "{\"is\":\"declared\",\"declared\":\"shop.Open\"},"
                        + "{\"is\":\"declared\",\"declared\":\"shop.Closed\"}],"
                        + "\"form\":{\"is\":\"discriminated\",\"tag\":\"type\",\"contents\":\"value\"}}");
        // One unit, a case of two sums, and each sum answers for its own form: the unit's form
        // is not what decides it.
        assertThat(written).contains(
                "\"name\":\"Phase\",\"by\":\"amodule\",\"is\":\"sum\",\"cases\":["
                        + "{\"is\":\"declared\",\"declared\":\"shop.Pending\"},"
                        + "{\"is\":\"declared\",\"declared\":\"shop.Closed\"}],"
                        + "\"form\":{\"is\":\"enumeration\"}}");
    }

    @Test
    void anAnswerNobodyNamedCarriesItsCasesBesideItsType() throws Exception {
        assertThat(written()).contains(
                "\"name\":\"bill\",\"is\":\"body\",\"parameters\":{\"named\":[{\"name\":\"n\",\"input\":{\"is\":\"scalar\",\"scalar\":\"INT\"}}]},"
                        + "\"output\":{\"is\":\"cases\",\"type\":{\"union\":["
                        + "{\"is\":\"declared\",\"declared\":\"shop.Issued\"},"
                        + "{\"is\":\"declared\",\"declared\":\"shop.UnknownSku\"}]},"
                        + "\"cases\":[{\"is\":\"declared\",\"declared\":\"shop.Issued\"},"
                        + "{\"is\":\"declared\",\"declared\":\"shop.UnknownSku\"}],"
                        + "\"form\":{\"is\":\"discriminated\",\"tag\":\"type\",\"contents\":\"value\"}}");
    }

    /**
     * A primitive standing as a member of an answer crosses as the case it is. Whether a value of
     * that union can be laid out here is the driver's question, and it is not the writer's to
     * refuse the document over.
     */
    @Test
    void aPrimitiveMemberOfAnAnswerCrossesAsTheCaseItIs() throws Exception {
        assertThat(written()).contains(
                "\"cases\":[{\"is\":\"primitive\",\"prim\":\"INT\"},"
                        + "{\"is\":\"declared\",\"declared\":\"shop.NotFound\"}]");
    }

    private static final Fixture<CheckedProgram> LISTS = Checked.fixture("""
                module lists exposing ( none, Bag )

                data Bag = { items: List<Int> }

                behavior none : (n: Int) -> Bag
                """);

    @Test
    void aCollectionTypeCrossesWholeRatherThanRefusingTheDocument() throws Exception {
        String written = ProgramWriter.written(LISTS.get());

        assertThat(written).contains(
                "{\"name\":\"items\",\"binding\":0,\"codec\":{\"is\":\"listof\","
                        + "\"element\":{\"is\":\"scalar\",\"scalar\":\"INT\"}}}");
    }
}
