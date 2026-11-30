package souther.bindings.php;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.HostSuite;
import souther.nativecode.Checked;
import souther.nativecode.NativeCompiler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a host calls and what a host constructs are two surfaces. A published behavior may depend
 * on one its module keeps (upstream ADR-0068: a callee arrives bound), which a host has no name for
 * and still builds a capability of wherever the published one is called. So the kept one has no
 * function and no class, and is constructed all the same.
 */
class APhpHostConstructsWhatAPublishedBehaviorRequiresTest {

    private static final String DEMO = """
            module demo exposing ( Price, outer )

            data Price = Int

            behavior listed : () -> Price

            behavior adjusted : () -> Price
                depends on listed
            let adjusted (listed) = listed()

            behavior outer : () -> Price
                depends on adjusted
            let outer (adjusted) = adjusted()
            """;

    private static final String HOST = """
            <?php
            declare(strict_types=1);

            require $argv[1] . '/vendor/autoload.php';
            require $argv[2] . '/autoload.php';

            $binding = \\Acme\\Binding::load($argv[3]);
            echo "outer: ", $binding->run(fn (): int => \\Acme\\Demo\\Behaviors::outer()->value(),
                \\Acme\\Demo\\Injections::of(
                    listed: fn (): \\Acme\\Demo\\Price => \\Acme\\Demo\\Price::of(42)->getOrThrow())), "\\n";
            // A class or an interface: either would be something written for it.
            echo "a class for what the module keeps: ", class_exists(\\Acme\\Demo\\Adjusted::class)
                || interface_exists(\\Acme\\Demo\\Adjusted::class) ? "yes" : "no", "\\n";
            """;

    /** The library of {@link #DEMO}, built once for the class: no test changes it. */
    private static NativeCompiler.Library demo;

    /** The library of {@link #DEMO}, built into {@code into} if it is not yet built. */
    private static synchronized NativeCompiler.Library demo(Path into)
            throws IOException, InterruptedException {
        if (demo == null) {
            demo = NativeCompiler.library(Checked.of(List.of(DEMO)), into);
        }
        return demo;
    }

    private static final HostSuite.Scenario SCENARIO = PhpHost.HOSTS.scenario(HOST,
            into -> HostSuite.bound(demo(into.resolve("demo")), "Acme"));

    @Test
    void aBehaviorTheModuleKeepsIsConstructedWhereAPublishedOneRequiresIt() throws Exception {
        assertThat(HostSuite.ran(SCENARIO)).isEqualTo("""
                outer: 42
                a class for what the module keeps: no
                """);
    }

    @Test
    void theManifestConstructsTheKeptOneAndCallsOnlyThePublishedOne(@TempDir Path into)
            throws Exception {
        JsonNode module = JsonMapper.builder().build().readTree(demo(into).manifest().toFile())
                .get("modules").get(0);
        assertThat(module.get("behaviors").findValuesAsString("name")).doesNotContain("adjusted");
        assertThat(module.get("constructions").findValuesAsString("name"))
                .contains("outer", "adjusted");
    }
}
