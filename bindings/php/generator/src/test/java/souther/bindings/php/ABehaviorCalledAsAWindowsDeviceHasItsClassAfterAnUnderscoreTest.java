package souther.bindings.php;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The class of what is generated for a behavior is the generator's to name, and is a file and a
 * directory: where Windows reads the name as a device, it is written after {@code _}, as a word PHP
 * reserves is, and the binding is not refused for it.
 */
class ABehaviorCalledAsAWindowsDeviceHasItsClassAfterAnUnderscoreTest {

    @Test
    void aDevicesNameIsWrittenAfterAnUnderscoreAndNoOtherIs() {
        assertThat(PhpNames.place("nul")).isEqualTo("_Nul");
        assertThat(PhpNames.place("com1")).isEqualTo("_Com1");
        assertThat(PhpNames.place("console")).isEqualTo("Console");
        assertThat(PhpNames.place("com10")).isEqualTo("Com10");
    }
}
