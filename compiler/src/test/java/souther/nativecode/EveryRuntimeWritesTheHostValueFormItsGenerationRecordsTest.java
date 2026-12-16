package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A binding runtime writes a host's value in the host value form, whose tags and depth are the ABI
 * generation's, and states them in its own language, for a runtime that is published without the
 * abi crate beside it. Each statement is held here to the record of the generation the runtime
 * calls a library as: a tag one side numbers otherwise is a value the library reads as another kind,
 * and no test of either side alone would see it.
 *
 * <p>A runtime states only the tags it writes: raoh-php never holds a float apart from its lexeme,
 * so the PHP runtime has no float tag. The Rust runtime's tags are held to the crate's by that
 * runtime's own test, which has the crate as a dependency.
 */
class EveryRuntimeWritesTheHostValueFormItsGenerationRecordsTest {

    @Test
    void theGoRuntimesTagsAreTheGenerations() throws IOException {
        Path go = Repository.file("bindings", "go", "runtime");
        Map<String, Long> stated = new TreeMap<>();
        Matcher each = Pattern.compile("(?m)^\\s*hostValue(\\w+)\\s+(?:byte\\s+)?=\\s+(\\d+)$")
                .matcher(Files.readString(go.resolve("hostvalue.go"), StandardCharsets.UTF_8));
        while (each.find()) {
            stated.put("HOST_VALUE_" + snake(each.group(1)), Long.parseLong(each.group(2)));
        }

        assertThat(stated).as("the Go runtime states the whole form").hasSize(13);
        assertThat(recorded(generation(go.resolve("native_unix.go"),
                "(?m)^const ABIGeneration uint32 = (\\d+)$"))).containsAllEntriesOf(stated);
    }

    @Test
    void thePhpRuntimesTagsAreTheGenerations() throws IOException {
        Path php = Repository.file("bindings", "php", "runtime", "src");
        Map<String, Long> stated = new TreeMap<>();
        Matcher each = Pattern.compile("(?m)^    private const (HOST_VALUE_\\w+) = (\\d+);$")
                .matcher(Files.readString(php.resolve("Session.php"), StandardCharsets.UTF_8));
        while (each.find()) {
            stated.put(each.group(1), Long.parseLong(each.group(2)));
        }

        assertThat(stated).as("the PHP runtime states every tag but the float's").hasSize(12)
                .doesNotContainKey("HOST_VALUE_FLOAT");
        assertThat(recorded(generation(php.resolve("NativeLibrary.php"),
                "(?m)^    public const ABI_GENERATION = (\\d+);$"))).containsAllEntriesOf(stated);
    }

    /** {@code EmptyArrayOrObject} as {@code EMPTY_ARRAY_OR_OBJECT}. */
    private static String snake(String camel) {
        return camel.replaceAll("(?<=[a-z])(?=[A-Z])", "_").toUpperCase(Locale.ROOT);
    }

    /** The {@code HOST_VALUE_*} constants the record of {@code generation} states. */
    private static Map<String, Long> recorded(int generation) throws IOException {
        Map<String, Long> constants = new TreeMap<>();
        Matcher each = Pattern.compile("(?m)^const (HOST_VALUE_\\w+) = (\\d+)$").matcher(Files.readString(
                Repository.file("native", "crates", "abi", "generations", generation + ".txt"),
                StandardCharsets.UTF_8));
        while (each.find()) {
            constants.put(each.group(1), Long.parseLong(each.group(2)));
        }
        assertThat(constants).as("generation %s records the host value form", generation).isNotEmpty();
        return constants;
    }

    private static int generation(Path file, String declaration) throws IOException {
        Matcher it = Pattern.compile(declaration).matcher(Files.readString(file, StandardCharsets.UTF_8));
        assertThat(it.find()).as("%s declares the generation as %s", file, declaration).isTrue();
        return Integer.parseInt(it.group(1));
    }
}
