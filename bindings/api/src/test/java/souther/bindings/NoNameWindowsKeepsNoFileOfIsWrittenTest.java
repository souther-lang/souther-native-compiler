package souther.bindings;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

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
 * them, and every ASCII character between two letters ({@code scripts/names-on-disks.py}
 * writes it again). That rule is Windows' alone; which names are an entry of their own in a
 * directory at all is this repository's, and held here apart from it.
 */
class NoNameWindowsKeepsNoFileOfIsWrittenTest {

    /**
     * The names of the table Windows does not reserve and no directory holds an entry of: the
     * directory itself and the one above it.
     */
    private static final Set<String> IN_A_PATH = Set.of(".", "..");

    @Test
    void everyNameIsAnsweredAsCPythonAnswersIt() {
        List<String> missed = new ArrayList<>();
        List<String> needless = new ArrayList<>();
        int reserved = 0;
        for (DiskTables.Line line : DiskTables.lines("windows-reserved-names.txt", "CPython")) {
            String name = line.names().getFirst();
            reserved += line.holds() ? 1 : 0;
            if (Output.takesAsAName(name) == line.holds() && !IN_A_PATH.contains(name)) {
                (line.holds() ? missed : needless).add(line.written());
            }
        }
        assertThat(IN_A_PATH).noneMatch(Output::takesAsAName);
        assertThat(reserved).as("names the table says Windows reserves").isPositive();
        assertThat(missed).as("reserved, and taken").isEmpty();
        assertThat(needless).as("not reserved, and refused").isEmpty();
    }

    /**
     * A name is taken only where it is an entry of its own in its directory: not the directory
     * itself or the one above it, which Windows does not reserve and no disk keeps a file of, and
     * not a short name Windows may have given another file there. A name beside those is taken.
     * Which names are short ones is as Go's {@code module.CheckImportPath} answered for each.
     */
    @Test
    void aNameThatIsNoEntryOfItsOwnIsNotTaken() {
        assertThat(List.of("", ".", "..", "ORDERS~1.PHP", "orders~12", "a~0.tar.gz", "~1", "x~1"))
                .noneMatch(Output::takesAsAName);
        assertThat(List.of("...x", ".a", "a.b", "a~", "a~1b", "a~b1", "a.b~1", "Order.php"))
                .allMatch(Output::takesAsAName);
    }

    /**
     * Every name of a path is asked, whether a generator takes its directory itself or it is under
     * one thing's, so what is written stays under the directory it is written into and no two
     * things are one file there.
     */
    @Test
    void aNameNotTakenIsRefusedAtAnyDepthAndUnderOneThingsDirectory() {
        Output output = new Output();
        output.shared(List.of("M"), "module `m`");
        output.owned(List.of("M"), "Line", "the type `Line`");

        for (String name : List.of("", ".", "..", "ORDER~1.PHP", "Con.php", "Order.")) {
            assertThatThrownBy(() -> output.file(List.of("M", name), "x")).as(name)
                    .isInstanceOf(NotBindable.class).hasMessageContaining("M/" + name);
            assertThatThrownBy(() -> output.shared(List.of("M", name), "module `m.x`")).as(name)
                    .isInstanceOf(NotBindable.class).hasMessageContaining("module `m.x`");
            assertThatThrownBy(() -> output.owned(List.of("M"), name, "something")).as(name)
                    .isInstanceOf(NotBindable.class);
            assertThatThrownBy(() -> output.file(List.of("M", "Line", name, "a.php"), "x"))
                    .as(name).isInstanceOf(NotBindable.class)
                    .hasMessageContaining("M/Line/" + name);
        }
        assertThatThrownBy(() -> output.owned(List.of("M"), "LPT².d", "something"))
                .isInstanceOf(NotBindable.class).hasMessageContaining("Windows");
    }

}
