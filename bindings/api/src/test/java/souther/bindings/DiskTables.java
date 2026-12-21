package souther.bindings;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A table {@code scripts/names-on-disks.py} wrote of what a disk says of names: a first line saying
 * what wrote it, after {@code #}, and lines of {@code 1} or {@code 0} and one or two names.
 */
final class DiskTables {

    private DiskTables() {
    }

    /** What a line says: whether it holds, and the names it is of, each as it is spelt. */
    record Line(boolean holds, List<String> names, String written) {
    }

    /** The lines of {@code resource}, once its first line says {@code writer} wrote it. */
    static List<Line> lines(String resource, String writer) {
        List<String> lines;
        try (InputStream in = Objects.requireNonNull(
                DiskTables.class.getResourceAsStream(resource), resource)) {
            lines = new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        assertThat(lines.getFirst()).as("what wrote " + resource).startsWith("# " + writer + " ");
        return lines.subList(1, lines.size()).stream().map(line -> new Line(line.charAt(0) == '1',
                Arrays.stream(line.substring(2).split(" ")).map(DiskTables::unescaped).toList(),
                line.substring(2))).toList();
    }

    /**
     * A name as the table writes it: a backslash, {@code u} and four hexadecimal digits for a
     * space, a backslash and what is not printable ASCII.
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
