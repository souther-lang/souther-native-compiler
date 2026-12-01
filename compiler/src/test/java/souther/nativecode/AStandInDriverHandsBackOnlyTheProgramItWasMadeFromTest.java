package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@link StandInDriver} promises a test of the command: handed the document it was made from,
 * it writes what the real driver wrote and says where, five files, as the driver does; handed any
 * other, or asked for anything but a library, it fails and writes nothing, so a test that changed
 * its program is told rather than handed another program's library.
 */
class AStandInDriverHandsBackOnlyTheProgramItWasMadeFromTest {

    private static final Fixture<Path> DRIVER = StandInDriver.forLibraryOf("tiny.sou", """
            module tiny exposing ( Count )

            data Count = Int
            """);

    @Test
    void theDocumentItWasMadeFromIsHandedBackAsTheDriverWroteIt(@TempDir Path into)
            throws Exception {
        Path driver = DRIVER.get();
        Ran ran = run(driver, driver.resolveSibling("document"), "--library",
                into.resolve("out").toString());

        assertThat(ran.ended()).as(ran.said()).isZero();
        assertThat(ran.printed().lines().toList()).hasSize(5).allSatisfy(it -> {
            Path written = Path.of(it);
            assertThat(written).startsWith(into);
            // What the real driver wrote, byte for byte, and not a file of the same name.
            assertThat(Files.mismatch(driver.resolveSibling("library")
                    .resolve(written.getFileName()), written)).isEqualTo(-1L);
        });
    }

    @Test
    void anyOtherDocumentOrAskIsRefusedAndWritesNothing(@TempDir Path into) throws Exception {
        Path driver = DRIVER.get();
        Path other = Files.writeString(into.resolve("other"), "{}", StandardCharsets.UTF_8);

        Ran anotherProgram = run(driver, other, "--library", into.resolve("out").toString());
        Ran anObject = run(driver, driver.resolveSibling("document"));

        assertThat(anotherProgram.ended()).isEqualTo(65);
        assertThat(anObject.ended()).isEqualTo(64);
        assertThat(into.resolve("out")).doesNotExist();
    }

    private record Ran(int ended, String printed, String said) {}

    private static Ran run(Path driver, Path document, String... arguments) throws Exception {
        List<String> command = new java.util.ArrayList<>(List.of(driver.toString()));
        command.addAll(List.of(arguments));
        Path said = Files.createTempFile("stand-in", ".said");
        Process process = new ProcessBuilder(command).redirectInput(document.toFile())
                .redirectError(said.toFile()).start();
        String printed =
                new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int ended = process.waitFor();
        String saying = Files.readString(said, StandardCharsets.UTF_8);
        Files.delete(said);
        return new Ran(ended, printed, saying);
    }
}
