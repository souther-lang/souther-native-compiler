package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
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
 * so the PHP runtime has no float tag. Each states every tag that opens a container, which the
 * depth counts, as the record lists them: a writer and the reading that count different levels
 * write a form the reading refuses as broken. The Rust runtime's tags are held to the crate's by
 * that runtime's own test, which has the crate as a dependency.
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
        int generation = generation(go.resolve("native_unix.go"), "(?m)^const ABIGeneration uint32 = (\\d+)$");
        assertThat(recorded(generation)).containsAllEntriesOf(stated);

        Matcher containers = Pattern.compile("(?m)^var hostValueContainers = \\[]byte\\{([^}]*)}$")
                .matcher(Files.readString(go.resolve("hostvalue.go"), StandardCharsets.UTF_8));
        assertThat(containers.find()).as("the Go runtime states the containers").isTrue();
        assertThat(tagsOf(containers.group(1), "hostValue", stated, true))
                .isEqualTo(recordedContainers(generation));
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
        int generation = generation(php.resolve("NativeLibrary.php"),
                "(?m)^    public const ABI_GENERATION = (\\d+);$");
        assertThat(recorded(generation)).containsAllEntriesOf(stated);

        Matcher containers = Pattern.compile("(?ms)^    private const HOST_VALUE_CONTAINERS = \\[(.*?)];$")
                .matcher(Files.readString(php.resolve("Session.php"), StandardCharsets.UTF_8));
        assertThat(containers.find()).as("the PHP runtime states the containers").isTrue();
        assertThat(tagsOf(containers.group(1), "self::", stated, false))
                .isEqualTo(recordedContainers(generation));
    }

    /**
     * The numbers of the tags {@code listed} names, each written {@code prefix} and its name, as
     * the runtime states them: camel case after the prefix where {@code camel}, the constant's own
     * name otherwise.
     */
    private static List<Long> tagsOf(String listed, String prefix, Map<String, Long> stated, boolean camel) {
        return Arrays.stream(listed.split(",")).map(String::strip).filter(it -> !it.isEmpty())
                .map(it -> {
                    assertThat(it).startsWith(prefix);
                    String name = it.substring(prefix.length());
                    String constant = camel ? "HOST_VALUE_" + snake(name) : name;
                    assertThat(stated).as("%s is a tag the runtime states", it).containsKey(constant);
                    return stated.get(constant);
                })
                .toList();
    }

    /** The tags the record of {@code generation} says open a container, in its order. */
    private static List<Long> recordedContainers(int generation) throws IOException {
        Matcher line = Pattern.compile("(?m)^host value containers \\[([0-9, ]*)]$").matcher(Files.readString(
                Repository.file("native", "crates", "abi", "generations", generation + ".txt"),
                StandardCharsets.UTF_8));
        assertThat(line.find()).as("generation %s records the containers", generation).isTrue();
        return Arrays.stream(line.group(1).split(",")).map(String::strip).map(Long::parseLong).toList();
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
