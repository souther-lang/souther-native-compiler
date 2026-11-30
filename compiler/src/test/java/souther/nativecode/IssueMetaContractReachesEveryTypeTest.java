package souther.nativecode;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What every host's test of its issue metadata is held to has an issue of each type the library
 * writes, so a type added to the metadata without a document that reaches it fails here, before a
 * host could take it for one it never sees.
 */
class IssueMetaContractReachesEveryTypeTest {

    /** What the JVM's decoders answer, which is compiled to classes before the tests start. */
    private static final Fixture<String> EXPECTED = Fixture.of(IssueMetaContract::expected);

    @Test
    void theJvmsAnswersHoldAValueOfEveryTypeTheMetadataWrites() throws Exception {
        assertThat(IssueMetaContract.typesIn(EXPECTED.get()))
                .isEqualTo(IssueMetaContract.metaTypes());
    }
}
