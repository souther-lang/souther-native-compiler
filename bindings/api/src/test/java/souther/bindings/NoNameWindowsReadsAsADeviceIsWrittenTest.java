package souther.bindings;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Windows reads {@code CON}, {@code NUL}, {@code COM1} and the rest as devices, in any case and
 * whatever follows the first dot, so no file or directory of a binding is called one, wherever it
 * is generated: the binding written on one machine is the one checked out on another.
 */
class NoNameWindowsReadsAsADeviceIsWrittenTest {

    @Test
    void aDevicesNameIsTakenForNoFileOrDirectoryAtAnyDepth() {
        Output output = new Output();
        output.shared(List.of("M"), "module `m`");

        assertThatThrownBy(() -> output.file(List.of("M", "Con.php"), "x"))
                .isInstanceOf(NotBindable.class).hasMessageContaining("M/Con.php")
                .hasMessageContaining("device");
        assertThatThrownBy(() -> output.shared(List.of("M", "aux"), "module `m.aux`"))
                .isInstanceOf(NotBindable.class).hasMessageContaining("module `m.aux`");
        assertThatThrownBy(() -> output.owned(List.of("M"), "LPT9.d", "something"))
                .isInstanceOf(NotBindable.class);
    }

    @Test
    void aNameIsADevicesOnlyBeforeItsFirstDotAndWholly() {
        assertThat(List.of("con", "CON", "Nul.php", "com1", "lpt9.tar.gz"))
                .allMatch(Output::namesADevice);
        assertThat(List.of("con-", "_Con", "console", "com10", "icon.php", "x.con"))
                .noneMatch(Output::namesADevice);
    }
}
