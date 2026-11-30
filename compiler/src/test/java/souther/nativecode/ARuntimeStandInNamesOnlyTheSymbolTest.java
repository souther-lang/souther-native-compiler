package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A stand-in for a runtime function renames the symbol the object's symbol table names, and
 * nothing else the object holds: text that spells the same name is left as it is.
 *
 * <p>An object of the host's own format, made by the host's C compiler: Mach-O where the build
 * runs on macOS and ELF where it runs on Linux, which are the two the stand-ins are read in.
 */
class ARuntimeStandInNamesOnlyTheSymbolTest {

    @Test
    void theSymbolIsRenamedAndTheTextSpellingItIsNot(@TempDir Path into) throws Exception {
        Path source = into.resolve("calls.c");
        Files.writeString(source, """
                extern unsigned char souther_rational_compare(void);
                const char *spelt = "souther_rational_compare";
                unsigned char called(void) { return souther_rational_compare(); }
                """);
        Path object = into.resolve("calls.o");
        run(List.of("cc", "-c", "-o", object.toString(), source.toString()));

        NativeArtifacts.RuntimeStandIn standIn = new NativeArtifacts.RuntimeStandIn(
                "souther_rational_compare", "void", "unsigned char", "return 2;");
        byte[] renamed = standIn.pointedAway(Files.readAllBytes(object));
        Files.write(object, renamed);

        String undefined = run(List.of("nm", "-u", object.toString()));
        assertThat(undefined).contains("standin_rational_compare")
                .doesNotContain("souther_rational_compare");
        assertThat(new String(renamed, StandardCharsets.ISO_8859_1))
                .contains("souther_rational_compare");
    }

    private static String run(List<String> command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String said = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as("%s: %s", command, said).isZero();
        return said;
    }
}
