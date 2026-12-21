package souther.nativecode.transport;

import org.junit.jupiter.api.Test;
import souther.compiler.Compiler;
import souther.compiler.meta.ModulePath;
import souther.compiler.program.CheckedProgram;
import souther.nativecode.Checked;
import souther.nativecode.Fixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a module's code copied of another build's declarations crosses with the module, as the
 * checker recorded it.
 *
 * <p>The driver holds an object to these copies (`linkage`, tested there over documents written for
 * the purpose), so a writer that dropped them would leave every copy unheld, and a link that
 * accepts would not say so. Asked of the document a real compile writes, and of nothing built.
 */
class WhatAModuleCopiedCrossesWithItTest {

    private static final String RULES = """
            module lib.rules exposing ( threshold, doubled, Priced )

            let threshold = 100

            let doubled (n: Int) : Int = n * 2

            data Priced = { price: Int }
                invariant priced = price >= 0
            """;

    private static final String COPYING = """
            module app.judges exposing ( Order, judged )
            import lib.rules ( threshold, doubled, Priced )

            data Order = { ...Priced, count: Int }

            behavior judged : (n: Int) -> Bool
            let judged (n) = doubled(n) >= threshold
            """;

    private static final Fixture<CheckedProgram> COPYING_BUILT =
            Fixture.of(() -> ModulePath.of(Compiler.compile(RULES)))
                    .map(path -> Checked.of(List.of(COPYING), path));

    @Test
    void aConstantAHelperAndSpreadClausesCrossAsWhatTheModuleCopied() throws Exception {
        String written = ProgramWriter.written(COPYING_BUILT.get());

        JsonNode requires = JsonMapper.builder().build().readTree(written)
                .get("modules").get(0).get("copies").get("requires");
        List<String> copied = new ArrayList<>();
        for (JsonNode copy : requires) {
            copied.add(copy.get("kind").asString() + " " + copy.get("module").asString() + "."
                    + copy.get("name").asString() + " as " + copy.get("form").asString());
        }

        assertThat(copied).contains(
                "value lib.rules.threshold as constant",
                "helper lib.rules.doubled as closed helper",
                "invariant lib.rules.Priced as clauses");
    }
}
