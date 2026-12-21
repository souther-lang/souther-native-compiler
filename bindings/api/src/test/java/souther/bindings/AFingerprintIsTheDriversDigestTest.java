package souther.bindings;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A fingerprint worked out here is the digest the driver links into a library for the same bytes,
 * or a binding generated with one refuses every library linked with the other. Both halves are held
 * to one fixed pair, kept with the driver's tests.
 */
class AFingerprintIsTheDriversDigestTest {

    @Test
    void theFixedPairDigestsToWhatTheDriverAnswersForIt() throws Exception {
        Path vector = Path.of(System.getProperty("souther.repository"), "native", "crates",
                "compiler", "tests", "surface-fingerprint.txt");
        List<String> lines = Files.readAllLines(vector, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.startsWith("#"))
                .toList();

        SurfaceFingerprint found = SurfaceFingerprint.of(
                lines.get(0).getBytes(StandardCharsets.UTF_8),
                lines.get(1).getBytes(StandardCharsets.UTF_8));

        assertThat(found.hex()).isEqualTo(lines.get(2));
        assertThat(found.bytes()).hasSize(SurfaceFingerprint.LENGTH);
    }

    @Test
    void aFingerprintIsSixtyFourLowercaseHexadecimalDigits() {
        assertThatThrownBy(() -> new SurfaceFingerprint("AB".repeat(32)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SurfaceFingerprint("ab"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
