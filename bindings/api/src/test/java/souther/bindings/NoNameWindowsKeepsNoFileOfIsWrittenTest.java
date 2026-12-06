package souther.bindings;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Windows keeps no file of a device's name ({@code CON}, {@code NUL}, {@code COM1},
 * {@code CONIN$}, in any case, whatever follows the first dot and with spaces before it), of a name
 * holding a character it reserves, or of one ending in a dot or a space, which it takes off. So no
 * file or directory of a binding is called one, wherever it is generated: the binding written on
 * one machine is the one checked out on another.
 *
 * <p>Which names those are is held to CPython's {@code ntpath}, which states the rule from
 * Microsoft's page apart from this repository: {@code windows-reserved-names.txt} is what it
 * answered for every device in three cases with every ending the rule reads, the names beside
 * them, and every ASCII character between two letters ({@code scripts/windows-reserved-names.py}
 * writes it again).
 */
class NoNameWindowsKeepsNoFileOfIsWrittenTest {

    @Test
    void everyNameIsAnsweredAsCPythonAnswersIt() throws IOException {
        List<String> missed = new ArrayList<>();
        List<String> needless = new ArrayList<>();
        int reserved = 0;
        for (String line : table()) {
            String name = unescaped(line.substring(2));
            boolean expected = line.charAt(0) == '1';
            reserved += expected ? 1 : 0;
            if (Output.namesNoWindowsFile(name) != expected) {
                (expected ? missed : needless).add(line.substring(2));
            }
        }
        assertThat(reserved).as("names the table says Windows reserves").isPositive();
        assertThat(missed).as("reserved, and taken").isEmpty();
        assertThat(needless).as("not reserved, and refused").isEmpty();
    }

    @Test
    void aReservedNameIsTakenForNoFileOrDirectoryAtAnyDepth() {
        Output output = new Output();
        output.shared(List.of("M"), "module `m`");

        assertThatThrownBy(() -> output.file(List.of("M", "Con.php"), "x"))
                .isInstanceOf(NotBindable.class).hasMessageContaining("M/Con.php")
                .hasMessageContaining("Windows");
        assertThatThrownBy(() -> output.shared(List.of("M", "aux"), "module `m.aux`"))
                .isInstanceOf(NotBindable.class).hasMessageContaining("module `m.aux`");
        assertThatThrownBy(() -> output.owned(List.of("M"), "LPT².d", "something"))
                .isInstanceOf(NotBindable.class);
        assertThatThrownBy(() -> output.file(List.of("M", "Order."), "x"))
                .isInstanceOf(NotBindable.class);
    }

    private static List<String> table() throws IOException {
        try (InputStream in = Objects.requireNonNull(
                NoNameWindowsKeepsNoFileOfIsWrittenTest.class.getResourceAsStream(
                        "windows-reserved-names.txt"), "windows-reserved-names.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines().toList();
        }
    }

    /**
     * A name as the table writes it: a backslash, {@code u} and four hexadecimal digits for a
     * backslash and for what is not printable ASCII.
     */
    private static String unescaped(String written) {
        StringBuilder name = new StringBuilder();
        for (int at = 0; at < written.length(); at++) {
            if (written.startsWith("\\u", at)) {
                name.append((char) Integer.parseInt(written.substring(at + 2, at + 6), 16));
                at += 5;
            } else {
                name.append(written.charAt(at));
            }
        }
        return name.toString();
    }
}
