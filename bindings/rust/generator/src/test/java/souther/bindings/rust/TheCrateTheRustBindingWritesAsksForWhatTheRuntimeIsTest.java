package souther.bindings.rust;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A crate the binding writes depends on the runtime crate by a version, asks for the oldest Rust it
 * builds with, and states the protocol it was written for. The generator reads all three from the
 * runtime crate's files copied into its jar ({@link RuntimeCrate}), and this reads them from the
 * crate itself: a copy that is not the crate's, or a reading that takes a declaration for another
 * value, is a failure here and not every generated crate asking for what does not build it.
 */
class TheCrateTheRustBindingWritesAsksForWhatTheRuntimeIsTest {

    private static String runtime(String file, String declaration) throws IOException {
        Path at = Path.of(System.getProperty("souther.repository"), "bindings", "rust", "runtime")
                .resolve(file);
        Matcher said = Pattern.compile(declaration).matcher(Files.readString(at));
        assertThat(said.find()).as("the runtime crate's %s says %s", file, declaration).isTrue();
        return said.group(1);
    }

    @Test
    void itAsksForTheRustTheRuntimeAsksFor() throws IOException {
        assertThat(RuntimeCrate.the().rust())
                .isEqualTo(runtime("Cargo.toml", "(?m)^rust-version = \"([^\"]+)\"$"));
    }

    /** A caret requirement: the runtime's version is the one asked for, or a later one Cargo takes. */
    @Test
    void theRuntimeItDependsOnIsTheOneTheCrateIs() throws IOException {
        String version = runtime("Cargo.toml", "(?m)^version = \"([^\"]+)\"$");
        String[] asked = RuntimeCrate.the().requirement().split("\\.");
        String[] is = version.split("\\.");

        assertThat(is[0]).isEqualTo(asked[0]);
        if (asked[0].equals("0")) {
            assertThat(is[1]).as("a 0.x crate is compatible only within its minor").isEqualTo(asked[1]);
        }
    }

    @Test
    void itIsWrittenForTheProtocolTheRuntimeIs() throws IOException {
        assertThat(RuntimeCrate.the().protocol()).isEqualTo(Integer.parseInt(
                runtime("src/lib.rs", "(?m)^pub const PROTOCOL: u32 = (\\d+);$")));
    }
}
