package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.SurfaceFingerprint;
import souther.compiler.Compiler;
import souther.compiler.meta.ModulePath;
import souther.compiler.program.CheckedProgram;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A program that reaches a type another build declares is built for a host with that build's
 * object in it: a value of the type is built and read by that object, so a library without it is
 * a program missing part of itself.
 *
 * <p>What the library offers a host is what each object in it carries, so the other build's types
 * are declared in the header beside this program's, and a host builds a value of one of them to
 * hand to this program's behavior. Nothing here says what the other build offers: its object
 * does. And the surface the library says is of everything it offers, the other build's types
 * among them, since it is worked out at the link (souther-native-compiler#174).
 */
class ALibraryHoldsTheBuildsItReachesTest {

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

    private static final String BUILDING = """
            module app.order exposing ( Order, total )
            import lib.money ( Money, Price, Door, Settled )

            data Order = { price: Price, door: Door, settled: Settled, count: Int }
                invariant counted = count > 0

            behavior total : (order: Order) -> Int
            let total (order) = order.price.amount.value * order.count
            """;

    private static final String HARNESS = """
            #include <inttypes.h>
            #include <stdio.h>
            #include <string.h>
            #include "souther.h"

            static void text(souther_string said) {
                printf("%.*s", (int) souther_string_length(said),
                       (const char *) souther_string_bytes(said));
            }

            /* The value a construction's reading holds. */
            static souther_value built(souther_decoded reading) {
                return souther_decoded_value(reading);
            }

            int main(void) {
                int64_t scope = souther_scope_open();

                souther_decoded made = NULL;
                souther@_m_lib_m_money_t_Money_construct(3, &made);
                souther_value three = built(made);
                souther@_m_lib_m_money_t_Price_construct(three, &made);
                souther_value price = built(made);
                souther@_m_lib_m_money_t_Closed_construct(&made);
                souther_value closed = built(made);
                souther_status status =
                        souther@_m_app_m_order_t_Order_construct(price, closed, closed, 2, &made);
                souther_value order = built(made);
                int64_t total = -1;
                souther_status totalled = souther@_m_app_m_order_b_total(NULL, order, &total);
                souther_value door = NULL;
                souther@_m_app_m_order_t_Order_f_door(order, &door);
                printf("order: status %u, total %u %" PRId64 ", door %u\\n", status, totalled,
                       total, souther@_m_lib_m_money_t_Door_case(door));
                printf("written: ");
                text(souther@_m_app_m_order_t_Order_encode(order));
                printf("\\n");

                const char *json = "{\\"price\\":{\\"amount\\":-1},\\"door\\":{\\"type\\":\\"Closed\\"},"
                        "\\"settled\\":{\\"type\\":\\"Closed\\"},\\"count\\":1}";
                souther_decoded reading = NULL;
                souther@_m_app_m_order_t_Order_decode((const uint8_t *) json, (int64_t) strlen(json),
                                                      &reading);
                souther_issue issue = souther_decoded_issue(reading, 0);
                printf("read: ");
                text(souther_issue_path(issue));
                printf(" ");
                text(souther_issue_code(issue));
                printf("\\n");

                uint8_t surface[32];
                souther_surface_fingerprint(surface);
                printf("surface: ");
                for (int at = 0; at < 32; at++) {
                    printf("%02x", surface[at]);
                }
                printf("\\n");

                souther_scope_close(scope);
                return 0;
            }
            """;

    /** The program, checked once for the class against the other build: no test changes it. */
    private static final Fixture<CheckedProgram> BUILDING_BUILT =
            Fixture.of(() -> ModulePath.of(Compiler.compile(BUILT_BEFORE)))
                    .map(path -> Checked.of(List.of(BUILDING), path));

    /** The program built for a host with the other build's object in it. */
    private static final Fixture<NativeCompiler.Library> LIBRARY = Fixture.combine(
            BUILDING_BUILT, Checked.fixture(BUILT_BEFORE).map(NativeArtifacts::object),
            (program, before) -> NativeCompiler.library(program, List.of(before),
                    Fixture.directory("money")));

    /** {@code HARNESS} compiled against the library's header and linked with the library. */
    private static final Fixture<Path> HOST = LIBRARY.map(library -> {
        Path into = library.header().getParent();
        Path source = into.resolve("host.c");
        Files.writeString(source, Running.spelt(HARNESS), StandardCharsets.UTF_8);
        Path executable = into.resolve("host");
        said(List.of("cc", "-Wall", "-Werror", "-o", executable.toString(), source.toString(),
                "-I", into.toString(), library.library().toString(),
                "-Wl,-rpath," + library.library().getParent()));
        return executable;
    });

    @Test
    void aHostReachesBothBuildsThroughOneLibrary() throws Exception {
        NativeCompiler.Library library = LIBRARY.get();
        Path executable = HOST.get();

        String declarations = Files.readString(library.declarations(), StandardCharsets.UTF_8);
        assertThat(declarations)
                .contains("souther" + Running.ABI + "_m_lib_m_money_t_Money_construct(")
                .contains("souther" + Running.ABI + "_m_app_m_order_b_total(");

        // The surface the library says is the digest of the manifest and declarations written
        // beside it, which describe lib.money as well: worked out at the link, over every object in
        // it, and not of this program's object alone.
        SurfaceFingerprint written = SurfaceFingerprint.of(Files.readAllBytes(library.manifest()),
                Files.readAllBytes(library.declarations()));
        assertThat(said(List.of(executable.toString()))).isEqualTo("""
                order: status 0, total 0 6, door 1
                written: {"price":{"amount":3},"door":{"type":"Closed"},"settled":{"type":"Closed"},"count":2}
                read: /price/amount out_of_range
                surface: %s
                """.formatted(written.hex()));
    }

    /**
     * Without the other build's object, the program is not all there, and the link says which
     * module is missing before the linker is asked.
     */
    @Test
    @BuildsInTheTest("a library the driver refuses to link")
    void aLibraryWithoutTheBuildItReachesIsRefused(@TempDir Path into) throws Exception {
        CheckedProgram program = BUILDING_BUILT.get();
        assertThatThrownBy(
                        () -> NativeCompiler.library(program, List.of(), into))
                .hasMessageContaining("no object linked holds the module lib.money");
    }

    private static String said(List<String> command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String said = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new AssertionError(command.get(0) + " failed: " + said);
        }
        return said;
    }
}
